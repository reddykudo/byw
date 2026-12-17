package in.byw.payment.attempt;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import in.byw.payment.attempt.AttemptTransition.Aggregate;
import in.byw.payment.attempt.AttemptTransition.Attempt;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import in.byw.payment.attempt.EvidenceFailure.EvidenceConflict;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox & razorpay-test")
class AttemptRepository {
    Aggregate lockAggregate(Connection connection, UUID id) throws SQLException {
        String sql = """
                SELECT order_id, contributor_id, provider_order_id, status, amount_in_paise,
                       appreciation_amount_in_paise, commission_amount_in_paise, contributor_entitlement_in_paise,
                       estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise, created_at, expires_at,
                       payment_revision
                FROM payment_orders WHERE id = ? AND status IN ('CREATED', 'PAID') FOR UPDATE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new EvidenceConflict();
                }
                boolean paid = "PAID".equals(rows.getString("status"));
                if (paid != hasAcceptedAttempt(connection, id)) {
                    throw new EvidenceConflict();
                }
                return new Aggregate(id, rows.getObject("order_id", UUID.class),
                        rows.getObject("contributor_id", UUID.class), rows.getString("provider_order_id"), paid,
                        rows.getLong("amount_in_paise"), rows.getLong("appreciation_amount_in_paise"),
                        rows.getLong("commission_amount_in_paise"), rows.getLong("contributor_entitlement_in_paise"),
                        rows.getLong("estimated_gateway_fee_in_paise"), rows.getLong("estimated_gateway_tax_in_paise"),
                        rows.getTimestamp("created_at").toInstant(), rows.getTimestamp("expires_at").toInstant(),
                        rows.getLong("payment_revision"));
            }
        }
    }

    // Read after acquiring the parent lock so a concurrent winner is visible at READ COMMITTED.
    private boolean hasAcceptedAttempt(Connection connection, UUID id) throws SQLException {
        String sql = "SELECT id FROM payment_attempts WHERE payment_order_id = ? AND is_accepted";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    Attempt findAttempt(Connection connection, String providerPaymentId) throws SQLException {
        String sql = """
                SELECT id, payment_order_id, status, amount_in_paise, currency, captured_at, version
                FROM payment_attempts WHERE provider = 'RAZORPAY' AND provider_payment_id = ?
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, providerPaymentId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                Timestamp capture = rows.getTimestamp("captured_at");
                return new Attempt(rows.getObject("id", UUID.class), rows.getObject("payment_order_id", UUID.class),
                        PaymentStatus.valueOf(rows.getString("status")), rows.getLong("amount_in_paise"),
                        rows.getString("currency"), capture == null ? null : capture.toInstant(), rows.getLong("version"));
            }
        }
    }

    UUID save(Connection connection, Aggregate parent, Attempt prior, PaymentEvidence evidence,
              boolean accepted, Instant now) throws SQLException {
        String insert = """
                INSERT INTO payment_attempts (status, is_accepted, captured_at, verified_at, next_reconciliation_at,
                    updated_at, id, payment_order_id, provider_payment_id, amount_in_paise, currency, provider)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'RAZORPAY')
                """;
        String update = """
                UPDATE payment_attempts SET status = ?, is_accepted = ?, captured_at = ?,
                    verified_at = greatest(verified_at, ?), next_reconciliation_at = ?, updated_at = ?,
                    failure_code = NULL, failure_reason = NULL, version = version + 1
                WHERE id = ? AND payment_order_id = ? AND version = ?
                """;
        UUID id = prior == null ? UUID.randomUUID() : prior.id();
        try (var statement = connection.prepareStatement(prior == null ? insert : update)) {
            statement.setString(1, evidence.status().name());
            statement.setBoolean(2, accepted);
            // Persist at PostgreSQL precision so redelivery compares the same capture instant.
            statement.setTimestamp(3, evidence.capturedAt() == null ? null
                    : Timestamp.from(evidence.capturedAt().truncatedTo(ChronoUnit.MICROS)));
            statement.setTimestamp(4, Timestamp.from(now));
            statement.setTimestamp(5, evidence.status() == PaymentStatus.CAPTURED ? null : Timestamp.from(now.plusSeconds(60)));
            statement.setTimestamp(6, Timestamp.from(now));
            statement.setObject(7, id);
            statement.setObject(8, parent.id());
            if (prior == null) {
                statement.setString(9, evidence.providerPaymentId());
                statement.setLong(10, evidence.amountInMinorUnits());
                statement.setString(11, evidence.currency());
            } else {
                statement.setLong(9, prior.version());
            }
            if (statement.executeUpdate() != 1) {
                throw new EvidenceConflict();
            }
        }
        return id;
    }

    long advance(Connection connection, Aggregate parent, boolean accept, Instant now) throws SQLException {
        String sql = """
                UPDATE payment_orders SET status = CASE WHEN ? THEN 'PAID' ELSE status END,
                    payment_revision = payment_revision + 1, version = version + 1, updated_at = ?
                WHERE id = ? AND payment_revision = ?
                RETURNING payment_revision
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setBoolean(1, accept);
            statement.setTimestamp(2, Timestamp.from(now));
            statement.setObject(3, parent.id());
            statement.setLong(4, parent.revision());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new EvidenceConflict();
                }
                return rows.getLong(1);
            }
        }
    }

    void history(Connection connection, String source, UUID parentId, UUID attemptId, String type, String previous,
                 String next, String requestId, Instant occurredAt, long revision) throws SQLException {
        history(connection, source, parentId, attemptId, type, previous, next, requestId, occurredAt, revision, null);
    }

    void history(Connection connection, String source, UUID parentId, UUID attemptId, String type, String previous,
                 String next, String requestId, Instant occurredAt, long revision, PaymentEvidence.TimeSource timeSource)
            throws SQLException {
        String sql = """
                INSERT INTO payment_events (id, payment_order_id, payment_attempt_id, event_key,
                    event_type, event_source, previous_status, new_status, request_id, occurred_at, event_details)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, jsonb_strip_nulls(jsonb_build_object('timeSource', ?::text)))
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, parentId);
            statement.setObject(3, attemptId);
            statement.setString(4, type + ":" + parentId + ":" + revision);
            statement.setString(5, type);
            statement.setString(6, source);
            statement.setString(7, previous);
            statement.setString(8, next);
            statement.setString(9, requestId);
            statement.setTimestamp(10, occurredAt == null ? null : Timestamp.from(occurredAt));
            statement.setString(11, timeSource == null ? null : timeSource.name());
            statement.executeUpdate();
        }
    }

    void awaitEventTime(Connection connection, UUID paymentOrderId, PaymentEvidence evidence) throws SQLException {
        try (var query = connection.prepareStatement("""
                INSERT INTO payment_event_time_holds(payment_order_id, provider_payment_id, expected_status)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """)) {
            query.setObject(1, paymentOrderId);
            query.setString(2, evidence.providerPaymentId());
            query.setString(3, evidence.status().name());
            query.executeUpdate();
        }
    }

    void resolveEventTime(Connection connection, UUID paymentOrderId, PaymentEvidence evidence) throws SQLException {
        // A verified late capture supersedes a failure. A failure cannot disprove a capture.
        try (var query = connection.prepareStatement("""
                UPDATE payment_event_time_holds SET resolved_at = now()
                WHERE payment_order_id = ? AND provider_payment_id = ? AND resolved_at IS NULL
                  AND (expected_status = 'FAILED' OR ? = 'CAPTURED')
                """)) {
            query.setObject(1, paymentOrderId);
            query.setString(2, evidence.providerPaymentId());
            query.setString(3, evidence.status().name());
            query.executeUpdate();
        }
    }
}
