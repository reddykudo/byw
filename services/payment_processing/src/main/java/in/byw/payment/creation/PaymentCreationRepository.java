package in.byw.payment.creation;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
@Profile("sandbox")
class PaymentCreationRepository {
    private final DataSource database;
    private final Clock clock;

    PaymentCreationRepository(DataSource database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    record Claim(UUID paymentOrderId, long version) {}

    Claim reserveAndClaim(PaymentOrderRequest request, String requestId) {
        UUID paymentOrderId = UUID.randomUUID();
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try {
                reserveAggregate(connection, paymentOrderId, request);
                reserveKey(connection, paymentOrderId, request.orderId());
                recordEvent(connection, paymentOrderId, requestId, null, "INITIATED");
                long version = claim(connection, paymentOrderId);
                recordEvent(connection, paymentOrderId, requestId, "INITIATED", "CREATING");
                connection.commit();
                return new Claim(paymentOrderId, version);
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private void reserveAggregate(Connection connection, UUID id, PaymentOrderRequest request) throws SQLException {
        String sql = """
                INSERT INTO payment_orders (id, order_id, contributor_id, provider, amount_in_paise,
                    appreciation_amount_in_paise, commission_amount_in_paise, contributor_entitlement_in_paise,
                    estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise, expires_at)
                VALUES (?, ?, ?, 'RAZORPAY', ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (order_id) DO NOTHING
                """;
        var pricing = request.pricing();
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            statement.setObject(2, request.orderId());
            statement.setObject(3, request.contributorId());
            statement.setLong(4, pricing.totalPayableInPaise());
            statement.setLong(5, pricing.appreciationAmountInPaise());
            statement.setLong(6, pricing.commissionAmountInPaise());
            statement.setLong(7, pricing.contributorEntitlementInPaise());
            statement.setLong(8, pricing.estimatedGatewayFeeInPaise());
            statement.setLong(9, pricing.estimatedGatewayTaxInPaise());
            statement.setTimestamp(10, Timestamp.from(request.expiresAt()));
            if (statement.executeUpdate() != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
        }
    }

    private void reserveKey(Connection connection, UUID id, UUID key) throws SQLException {
        String sql = """
                INSERT INTO idempotency_keys (id, idempotency_key, operation, payment_order_id)
                VALUES (?, ?, 'CREATE_PAYMENT_ORDER', ?) ON CONFLICT (operation, idempotency_key) DO NOTHING
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, key);
            statement.setObject(3, id);
            if (statement.executeUpdate() != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
        }
    }

    private long claim(Connection connection, UUID id) throws SQLException {
        String sql = """
                UPDATE payment_orders SET status = 'CREATING', creation_attempt_count = creation_attempt_count + 1,
                    last_creation_attempt_at = ?, updated_at = ?, version = version + 1,
                    payment_revision = payment_revision + 1
                WHERE id = ? AND status = 'INITIATED' AND version = 0 AND expires_at > ?
                RETURNING version
                """;
        Timestamp now = Timestamp.from(clock.instant());
        try (var statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, now);
            statement.setTimestamp(2, now);
            statement.setObject(3, id);
            statement.setTimestamp(4, now);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT);
                }
                return rows.getLong("version");
            }
        }
    }

    long finish(Claim claim, String providerOrderId, String requestId) {
        String status = providerOrderId == null ? "UNKNOWN" : "CREATED";
        String sql = """
                UPDATE payment_orders SET status = ?, provider_order_id = ?, next_reconciliation_at = ?,
                    updated_at = ?, payment_revision = payment_revision + 1, version = version + 1
                WHERE id = ? AND status = 'CREATING' AND version = ?
                RETURNING payment_revision
                """;
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(sql)) {
                var now = clock.instant();
                statement.setString(1, status);
                statement.setString(2, providerOrderId);
                statement.setTimestamp(3, providerOrderId == null ? Timestamp.from(now.plusSeconds(60)) : null);
                statement.setTimestamp(4, Timestamp.from(now));
                statement.setObject(5, claim.paymentOrderId());
                statement.setLong(6, claim.version());
                long revision;
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT);
                    }
                    revision = rows.getLong(1);
                }
                recordEvent(connection, claim.paymentOrderId(), requestId, "CREATING", status);
                if (providerOrderId != null) {
                    completeKey(connection, claim.paymentOrderId());
                }
                connection.commit();
                return revision;
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private void completeKey(Connection connection, UUID paymentOrderId) throws SQLException {
        String sql = """
                UPDATE idempotency_keys SET status = 'COMPLETED', version = version + 1, updated_at = ?
                WHERE payment_order_id = ? AND operation = 'CREATE_PAYMENT_ORDER' AND status = 'PROCESSING'
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(clock.instant()));
            statement.setObject(2, paymentOrderId);
            if (statement.executeUpdate() != 1) {
                throw new IllegalStateException("Payment reservation lost");
            }
        }
    }

    private void recordEvent(Connection connection, UUID id, String requestId, String previous, String status)
            throws SQLException {
        String type = status.equals("UNKNOWN") ? "PROVIDER_ORDER_CREATION_UNKNOWN" : "PROVIDER_ORDER_" + status;
        String sql = """
                INSERT INTO payment_events (id, payment_order_id, event_key, event_type, event_source,
                                            previous_status, new_status, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, id);
            statement.setString(3, type + ":" + id + ":1");
            statement.setString(4, type);
            statement.setString(5, status.equals("CREATED") ? "PROVIDER_API" : "INTERNAL_API");
            statement.setString(6, previous);
            statement.setString(7, status);
            statement.setString(8, requestId);
            statement.executeUpdate();
        }
    }
}
