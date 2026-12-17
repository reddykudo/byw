package in.byw.payment.lifecycle;

import in.byw.payment.creation.PaymentOrderRequest.Pricing;
import in.byw.payment.lifecycle.PaymentState.*;
import java.sql.*;
import java.util.UUID;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

@Repository
@Profile("sandbox & razorpay-test")
class PaymentStore implements PaymentOrders {
    private final DataSource database;
    PaymentStore(DataSource database) { this.database = database; }

    interface Work<T> { T run(Connection connection) throws SQLException; }

    <T> T transaction(Work<T> work) {
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (RuntimeException | SQLException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException unavailable) {
            throw new PaymentFailure(SERVICE_UNAVAILABLE);
        }
    }

    @Override
    public PaymentState read(UUID orderId) {
        return transaction(connection -> load(connection, orderId, false));
    }

    PaymentState load(Connection connection, UUID orderId, boolean lock) throws SQLException {
        // Take the parent lock first so the following snapshot sees a concurrent winner.
        if (lock) {
            try (var statement = connection.prepareStatement("SELECT id FROM payment_orders WHERE order_id=? FOR UPDATE")) {
                statement.setObject(1, orderId);
                statement.executeQuery().close();
            }
        }
        String sql = """
                SELECT p.*, a.id AS accepted_id, a.captured_at, a.provider_payment_id,
                    EXISTS (SELECT FROM payment_event_time_holds WHERE payment_order_id=p.id
                        AND resolved_at IS NULL) AS awaiting_time,
                    EXISTS (SELECT FROM payment_attempts WHERE payment_order_id=p.id
                        AND status IN ('PENDING','AUTHORIZED')) AS unresolved,
                    EXISTS (SELECT FROM payment_attempts f WHERE f.payment_order_id=p.id AND f.status='FAILED'
                        AND NOT EXISTS (SELECT FROM payment_events e WHERE e.payment_attempt_id=f.id
                            AND e.event_type='PAYMENT_FAILED' AND e.occurred_at IS NOT NULL)) AS untimed_failure,
                    EXISTS (SELECT FROM payment_attempts WHERE payment_order_id=p.id
                        AND status='CAPTURED' AND NOT is_accepted) AS unexpected,
                    ARRAY(SELECT provider_payment_id FROM payment_attempts
                          WHERE payment_order_id=p.id AND status='FAILED') AS failed_ids
                FROM payment_orders p LEFT JOIN payment_attempts a ON a.payment_order_id=p.id AND a.is_accepted
                WHERE p.order_id=?
                """;
        try (var query = connection.prepareStatement(sql)) {
            query.setObject(1, orderId);
            try (var row = query.executeQuery()) {
                if (!row.next()) throw new PaymentFailure(PAYMENT_ORDER_NOT_FOUND);
                var price = new Pricing(row.getLong("appreciation_amount_in_paise"), row.getLong("commission_amount_in_paise"),
                        row.getLong("contributor_entitlement_in_paise"), row.getLong("estimated_gateway_fee_in_paise"),
                        row.getLong("estimated_gateway_tax_in_paise"), row.getLong("amount_in_paise"), "INR");
                UUID accepted = row.getObject("accepted_id", UUID.class);
                Capture capture = accepted == null ? null : new Capture(accepted, "CAPTURED", true,
                        price.totalPayableInPaise(), "INR", row.getTimestamp("captured_at").toInstant());
                long revision = row.getLong("payment_revision");
                return new PaymentState(orderId, row.getObject("id", UUID.class), row.getObject("contributor_id", UUID.class),
                        row.getString("provider_order_id"), row.getString("status"), revision, price,
                        row.getTimestamp("expires_at").toInstant(), row.getObject("payment_account_id") != null,
                        row.getBoolean("missing_event_time") || row.getBoolean("awaiting_time")
                                || row.getBoolean("unresolved") || row.getBoolean("untimed_failure"), row.getBoolean("unexpected"),
                        Set.of((String[]) row.getArray("failed_ids").getArray()),
                        revision > 0 && row.getLong("failed_revision") == revision,
                        revision > 0 && row.getLong("checkout_revision") == revision, capture,
                        row.getString("provider_payment_id"), row.getString("verification_payment_id"), row.getLong("discovery_version"));
            }
        }
    }

    @Override
    public Operation operation(UUID key) {
        return transaction(connection -> {
            try (var query = connection.prepareStatement("""
                    SELECT p.order_id, p.id, k.status FROM idempotency_keys k JOIN payment_orders p
                    ON p.id=k.payment_order_id WHERE k.operation='RETRY_PAYMENT' AND k.idempotency_key=?
                    """)) {
                query.setObject(1, key);
                try (var row = query.executeQuery()) {
                    if (!row.next()) throw new PaymentFailure(PAYMENT_RETRY_OPERATION_NOT_FOUND);
                    return new Operation(key, row.getObject(1, UUID.class), row.getObject(2, UUID.class), row.getString(3));
                }
            }
        });
    }

    @Override
    public PaymentState recordRetry(UUID orderId, UUID operationId,
                                    java.util.function.Consumer<PaymentState> validateLocked) {
        return transaction(connection -> {
            var current = load(connection, orderId, true);
            validateLocked.accept(current);
            reserve(connection, operationId, current.paymentOrderId());
            complete(connection, operationId, current.paymentOrderId(), current.accepted() == null);
            return current;
        });
    }

    private void reserve(Connection connection, UUID key, UUID id) throws SQLException {
        try (var insert = connection.prepareStatement("""
                INSERT INTO idempotency_keys(id,idempotency_key,operation,payment_order_id)
                VALUES (?,?,'RETRY_PAYMENT',?) ON CONFLICT DO NOTHING
                """)) {
            insert.setObject(1, UUID.randomUUID());
            insert.setObject(2, key);
            insert.setObject(3, id);
            if (insert.executeUpdate() != 1) throw new PaymentFailure(PAYMENT_RETRY_IN_PROGRESS);
        }
    }

    private void complete(Connection connection, UUID key, UUID id, boolean resume) throws SQLException {
        if (resume) update(connection, """
                UPDATE payment_orders SET checkout_revision=payment_revision+1,payment_revision=payment_revision+1,
                    version=version+1,updated_at=now() WHERE id=?
                """, id);
        update(connection, """
                UPDATE idempotency_keys SET status='COMPLETED',version=version+1,updated_at=now()
                WHERE operation='RETRY_PAYMENT' AND idempotency_key=? AND status='PROCESSING'
                """, key);
    }

    void update(Connection connection, String sql, UUID id) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            if (statement.executeUpdate() != 1) throw new PaymentFailure(CONFLICT);
        }
    }
}
