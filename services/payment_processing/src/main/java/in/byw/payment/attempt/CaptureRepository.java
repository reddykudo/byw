package in.byw.payment.attempt;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import in.byw.payment.attempt.AttemptTransition.Aggregate;
import in.byw.payment.attempt.AttemptTransition.Attempt;
import in.byw.payment.provider.PaymentProvider.GatewayCharges;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.attempt.EvidenceFailure.EvidenceConflict;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
@Profile("sandbox & razorpay-test")
class CaptureRepository {
    private final JsonMapper mapper;

    CaptureRepository(JsonMapper mapper) {
        this.mapper = mapper;
    }

    void ledger(Connection connection, Aggregate parent, UUID attemptId,
                PaymentEvidence payment, boolean accepted, String source) throws SQLException {
        UUID transactionId = UUID.randomUUID();
        String sql = """
                INSERT INTO financial_transactions (id, payment_attempt_id, order_id, transaction_key,
                    transaction_type, transaction_source, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, transactionId);
            statement.setObject(2, attemptId);
            statement.setObject(3, parent.orderId());
            statement.setString(4, (accepted ? "CAPTURE:" : "UNEXPECTED_CAPTURE:") + attemptId);
            statement.setString(5, accepted ? "PAYMENT_CAPTURE" : "UNEXPECTED_CAPTURE");
            statement.setString(6, source);
            statement.setTimestamp(7, payment.capturedAt() == null ? null : Timestamp.from(payment.capturedAt()));
            statement.executeUpdate();
        }

        FeeAdjustment charges = FeeAdjustment.between(GatewayCharges.UNKNOWN, payment.charges());
        writeEntries(connection, transactionId, parent, payment, accepted, charges);
    }

    void adjustCharges(Connection connection, Aggregate parent, Attempt attempt,
                       PaymentEvidence payment, Instant now) throws SQLException {
        // PaymentAttemptService holds the parent lock. Aggregate only the original and its fee corrections.
        String sql = """
                SELECT capture.id,
                       sum(entry.amount_in_minor_units) FILTER (WHERE entry.entry_type = 'ACTUAL_GATEWAY_FEE') AS fee,
                       sum(entry.amount_in_minor_units) FILTER (WHERE entry.entry_type = 'ACTUAL_GATEWAY_TAX') AS tax
                FROM financial_transactions capture
                JOIN financial_transactions charge ON charge.id = capture.id OR
                     (charge.related_transaction_id = capture.id AND charge.transaction_type = 'GATEWAY_FEE_ADJUSTMENT')
                JOIN financial_entries entry ON entry.financial_transaction_id = charge.id
                WHERE capture.payment_attempt_id = ? AND capture.order_id = ?
                  AND capture.transaction_type IN ('PAYMENT_CAPTURE', 'UNEXPECTED_CAPTURE')
                  AND entry.currency = ?
                GROUP BY capture.id
                """;
        UUID captureId;
        GatewayCharges previous;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, attempt.id());
            statement.setObject(2, parent.orderId());
            statement.setString(3, payment.currency());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new EvidenceConflict();
                }
                captureId = rows.getObject("id", UUID.class);
                previous = new GatewayCharges(total(rows.getBigDecimal("fee")), total(rows.getBigDecimal("tax")));
                if (rows.next()) {
                    throw new EvidenceConflict();
                }
            }
        }
        FeeAdjustment adjustment = FeeAdjustment.between(previous, payment.charges());
        if (adjustment.empty()) {
            return;
        }
        String update = """
                UPDATE payment_attempts SET version = version + 1, updated_at = ?, verified_at = greatest(verified_at, ?)
                WHERE id = ? AND payment_order_id = ? AND status = 'CAPTURED' AND version = ?
                """;
        try (var statement = connection.prepareStatement(update)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setTimestamp(2, Timestamp.from(now));
            statement.setObject(3, attempt.id());
            statement.setObject(4, parent.id());
            statement.setLong(5, attempt.version());
            if (statement.executeUpdate() != 1) {
                throw new EvidenceConflict();
            }
        }
        UUID transactionId = UUID.randomUUID();
        String insert = """
                INSERT INTO financial_transactions (id, payment_attempt_id, order_id, transaction_key,
                    transaction_type, transaction_source, related_transaction_id)
                VALUES (?, ?, ?, ?, 'GATEWAY_FEE_ADJUSTMENT', 'PROVIDER_API', ?)
                """;
        try (var statement = connection.prepareStatement(insert)) {
            statement.setObject(1, transactionId);
            statement.setObject(2, attempt.id());
            statement.setObject(3, parent.orderId());
            statement.setString(4, "GATEWAY_FEE_ADJUSTMENT:" + attempt.id() + ":" + attempt.version());
            statement.setObject(5, captureId);
            statement.executeUpdate();
        }
        try (var statement = connection.prepareStatement(INSERT_ENTRY)) {
            statement.setObject(2, transactionId);
            statement.setString(5, payment.currency());
            addCharges(statement, adjustment);
            statement.executeBatch();
        }
    }

    private static Long total(BigDecimal amount) {
        return amount == null ? null : amount.longValueExact();
    }

    private static final String INSERT_ENTRY = """
                INSERT INTO financial_entries (id, financial_transaction_id, entry_type, amount_in_minor_units, currency)
                VALUES (?, ?, ?, ?, ?)
                """;

    private void writeEntries(Connection connection, UUID transactionId, Aggregate parent,
                              PaymentEvidence payment, boolean accepted, FeeAdjustment charges) throws SQLException {
        try (var statement = connection.prepareStatement(INSERT_ENTRY)) {
            statement.setObject(2, transactionId);
            statement.setString(5, payment.currency());
            addEntry(statement, "CUSTOMER_PAYMENT", payment.amountInMinorUnits());
            if (accepted) {
                addEntry(statement, "CONTRIBUTOR_ENTITLEMENT", parent.entitlement());
                addEntry(statement, "PLATFORM_COMMISSION", parent.commission());
                addEntry(statement, "ESTIMATED_GATEWAY_FEE", parent.fee());
                addEntry(statement, "ESTIMATED_GATEWAY_TAX", parent.tax());
            }
            addCharges(statement, charges);
            statement.executeBatch();
        }
    }

    private void addCharges(PreparedStatement statement, FeeAdjustment charges) throws SQLException {
        if (charges.fee() != null) {
            addEntry(statement, "ACTUAL_GATEWAY_FEE", charges.fee());
        }
        if (charges.tax() != null) {
            addEntry(statement, "ACTUAL_GATEWAY_TAX", charges.tax());
        }
    }

    private void addEntry(PreparedStatement statement, String type, long amount) throws SQLException {
        statement.setObject(1, UUID.randomUUID());
        statement.setString(3, type);
        statement.setLong(4, amount);
        statement.addBatch();
    }

    private record Event(UUID eventId, int eventVersion, String eventType, Instant occurredAt, UUID orderId,
                         UUID contributorId, UUID paymentOrderId, long paymentRevision, Object data) {}
    private record Success(UUID paymentId, String paymentStatus, boolean accepted, long appreciationAmountInPaise,
                           long commissionAmountInPaise, long contributorEntitlementInPaise,
                           long estimatedGatewayFeeInPaise, long estimatedGatewayTaxInPaise,
                           long totalPaidInPaise, String currency, Instant capturedAt) {}
    private record Failure(UUID paymentId, String paymentStatus, boolean accepted, String failureCode,
                           Instant failedAt, boolean definitiveFailure, boolean hasUnresolvedPayments,
                           boolean hasAcceptedPayment) {}

    void enqueueSuccess(Connection connection, Aggregate parent, UUID attemptId, Instant capturedAt,
                        long revision, Instant now) throws SQLException {
        var data = new Success(attemptId, "CAPTURED", true, parent.appreciation(), parent.commission(),
                parent.entitlement(), parent.fee(), parent.tax(), parent.total(), "INR", capturedAt);
        var event = new Event(UUID.randomUUID(), 1, "PAYMENT_SUCCESSFUL", now, parent.orderId(),
                parent.contributorId(), parent.id(), revision, data);
        enqueue(connection, event, "PAYMENT_SUCCESSFUL:" + parent.orderId());
    }

    void enqueueFailure(Connection connection, Aggregate parent, UUID attemptId, Instant failedAt,
                        long revision, Instant now) throws SQLException {
        String sql = """
                SELECT p.missing_event_time OR EXISTS (
                    SELECT FROM payment_attempts WHERE payment_order_id=p.id AND status IN ('PENDING','AUTHORIZED')
                ) OR EXISTS (
                    SELECT FROM payment_event_time_holds WHERE payment_order_id=p.id AND resolved_at IS NULL
                )
                FROM payment_orders p WHERE p.id = ?
                """;
        boolean unresolved;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, parent.id());
            try (var rows = statement.executeQuery()) {
                rows.next();
                unresolved = rows.getBoolean(1);
            }
        }
        // A single failed attempt cannot establish that all provider attempts have been discovered.
        var data = new Failure(attemptId, "FAILED", false, "OTHER", failedAt, false, unresolved, parent.paid());
        var event = new Event(UUID.randomUUID(), 1, "PAYMENT_FAILED", now, parent.orderId(),
                parent.contributorId(), parent.id(), revision, data);
        enqueue(connection, event, "PAYMENT_FAILED:" + attemptId + ":" + revision);
    }

    private void enqueue(Connection connection, Event event, String key) throws SQLException {
        String sql = """
                INSERT INTO outbox_events (id, order_id, event_type, event_key, payload)
                VALUES (?, ?, ?, ?, ?::jsonb)
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, event.eventId());
            statement.setObject(2, event.orderId());
            statement.setString(3, event.eventType());
            statement.setString(4, key);
            statement.setString(5, mapper.writeValueAsString(event));
            statement.executeUpdate();
        }
    }
}
