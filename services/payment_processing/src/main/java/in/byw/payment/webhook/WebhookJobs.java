package in.byw.payment.webhook;

import in.byw.payment.attempt.PaymentEvidenceWriter;

import in.byw.payment.attempt.EvidenceFailure.MissingEventTime;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.ProviderOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox & razorpay-test")
class WebhookJobs {
    private static final Logger LOG = LoggerFactory.getLogger(WebhookJobs.class);
    private static final int MAX_ATTEMPTS = 6;
    private static final Duration LEASE = Duration.ofSeconds(60);
    private final DataSource database;
    private final Clock clock;

    WebhookJobs(DataSource database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    record Claim(UUID id, long version, int attempt, String requestId, String providerOrderId,
                 String providerPaymentId, String eventType, long paymentAttemptVersion,
                 WebhookTiming timing) {}

    enum Failure { STALE_OBSERVATION, MISSING_EVENT_TIME, PROVIDER_UNAVAILABLE, INCONSISTENT_EVIDENCE, UNKNOWN_ASSOCIATION }

    Optional<Claim> claim() throws SQLException {
        String sql = """
                WITH candidate AS (
                    SELECT id FROM webhook_events
                    WHERE status = 'PENDING' AND next_attempt_at <= ? AND attempt_count < ?
                    ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE webhook_events AS event
                SET status = 'PROCESSING', attempt_count = attempt_count + 1, next_attempt_at = NULL,
                    last_attempt_at = ?, updated_at = ?, locked_until = ?, version = version + 1
                FROM candidate WHERE event.id = candidate.id
                RETURNING event.id, event.version, event.attempt_count, event.request_id,
                          event.payload->>'providerOrderId', event.payload->>'providerPaymentId', event.event_type,
                          coalesce((SELECT attempt.version FROM payment_attempts attempt
                                    WHERE attempt.provider = event.provider
                                      AND attempt.provider_payment_id = (event.payload->>'providerPaymentId')), -1),
                          event.payload->>'status', (event.payload->>'amountInMinorUnits')::bigint,
                          event.payload->>'currency', (event.payload->>'eventCreatedAtSeconds')::bigint,
                          event.created_at
                """;
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            connection.setAutoCommit(true);
            var now = clock.instant();
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setInt(2, MAX_ATTEMPTS);
            statement.setTimestamp(3, Timestamp.from(now));
            statement.setTimestamp(4, Timestamp.from(now));
            statement.setTimestamp(5, Timestamp.from(now.plus(LEASE)));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Claim(rows.getObject(1, UUID.class), rows.getLong(2), rows.getInt(3),
                        rows.getString(4), rows.getString(5), rows.getString(6), rows.getString(7), rows.getLong(8),
                        new WebhookTiming(rows.getString(9), rows.getLong(10), rows.getString(11),
                                rows.getObject(12, Long.class), rows.getTimestamp(13).toInstant())));
            }
        }
    }

    void recoverExpired() throws SQLException {
        String sql = """
                WITH expired AS (
                    SELECT id FROM webhook_events WHERE status = 'PROCESSING' AND locked_until <= ?
                    ORDER BY locked_until, id LIMIT 50 FOR UPDATE SKIP LOCKED
                )
                UPDATE webhook_events AS event
                SET status = CASE WHEN attempt_count >= ? THEN 'FAILED' ELSE 'PENDING' END,
                    next_attempt_at = CASE WHEN attempt_count >= ? THEN NULL ELSE CAST(? AS timestamptz) END,
                    locked_until = NULL, last_error_code = 'LEASE_EXPIRED', version = version + 1, updated_at = ?
                FROM expired WHERE expired.id = event.id RETURNING event.status
                """;
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            connection.setAutoCommit(true);
            Timestamp now = Timestamp.from(clock.instant());
            statement.setTimestamp(1, now);
            statement.setInt(2, MAX_ATTEMPTS);
            statement.setInt(3, MAX_ATTEMPTS);
            statement.setTimestamp(4, now);
            statement.setTimestamp(5, now);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    if ("FAILED".equals(rows.getString(1))) {
                        LOG.atError().addKeyValue("operation", "WebhookJobs").log("Webhook lease expired at attempt limit");
                    }
                }
            }
        }
    }

    static Duration retryDelay(int attempt) {
        long maximumSeconds = Math.min(900, 30L << (attempt - 1));
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(30_000, maximumSeconds * 1000 + 1));
    }

    void retry(Claim claim, Failure failure) throws SQLException {
        String sql = """
                UPDATE webhook_events SET status = ?, next_attempt_at = ?, locked_until = NULL,
                    last_error_code = ?, updated_at = ?, version = version + 1
                WHERE id = ? AND version = ? AND status = 'PROCESSING' AND locked_until > ?
                """;
        boolean exhausted = claim.attempt() >= MAX_ATTEMPTS;
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            connection.setAutoCommit(true);
            var now = clock.instant();
            statement.setString(1, exhausted ? "FAILED" : "PENDING");
            statement.setTimestamp(2, exhausted ? null : Timestamp.from(now.plus(retryDelay(claim.attempt()))));
            statement.setString(3, failure.name());
            statement.setTimestamp(4, Timestamp.from(now));
            statement.setObject(5, claim.id());
            statement.setLong(6, claim.version());
            statement.setTimestamp(7, Timestamp.from(now));
            if (statement.executeUpdate() == 1 && exhausted) {
                LOG.atError().addKeyValue("reason", failure).log("webhook_retries_exhausted");
            }
        }
    }

    enum Completion { PROCESSED, STALE, UNKNOWN_ASSOCIATION, REFETCH }

    Completion complete(Claim claim, ProviderOrder order, PaymentEvidence payment, PaymentEvidenceWriter handler)
            throws SQLException {
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try {
                if (!lockCurrentClaim(connection, claim)) {
                    connection.rollback();
                    return Completion.STALE;
                }
                UUID aggregate = lockAggregate(connection, order);
                if (aggregate == null) {
                    connection.rollback();
                    return Completion.UNKNOWN_ASSOCIATION;
                }
                // A concurrent change during provider fetch requires a fresh quote before adjusting fees.
                if (payment.charges().known() && !currentAttemptVersion(connection, claim)) {
                    connection.rollback();
                    return Completion.REFETCH;
                }
                // The handler must also see extra and wrong-amount captures for the unexpected-capture ledger.
                // V5 requires top-level ledger writes. Missing timing records only a hold.
                try {
                    handler.apply(connection, aggregate, payment, claim.requestId(), "WEBHOOK");
                } catch (MissingEventTime missing) {
                    try (var hold = connection.prepareStatement("""
                            UPDATE payment_orders SET discovery_due_at=now(),
                                discovery_version=discovery_version+1 WHERE id=? AND status='CREATED'
                            """)) {
                        hold.setObject(1, aggregate);
                        hold.executeUpdate();
                    }
                    connection.commit();
                    throw missing;
                }
                if (!markProcessed(connection, claim)) {
                    connection.rollback();
                    return Completion.STALE;
                }
                connection.commit();
                return Completion.PROCESSED;
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        }
    }

    private boolean currentAttemptVersion(Connection connection, Claim claim) throws SQLException {
        String sql = "SELECT version FROM payment_attempts WHERE provider = 'RAZORPAY' AND provider_payment_id = ?";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, claim.providerPaymentId());
            try (var rows = statement.executeQuery()) {
                long version = rows.next() ? rows.getLong(1) : -1;
                return version == claim.paymentAttemptVersion();
            }
        }
    }

    private boolean lockCurrentClaim(Connection connection, Claim claim) throws SQLException {
        String sql = """
                SELECT locked_until FROM webhook_events
                WHERE id = ? AND version = ? AND status = 'PROCESSING' FOR UPDATE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, claim.id());
            statement.setLong(2, claim.version());
            try (var rows = statement.executeQuery()) {
                return rows.next() && rows.getTimestamp(1).toInstant().isAfter(clock.instant());
            }
        }
    }

    private UUID lockAggregate(Connection connection, ProviderOrder order) throws SQLException {
        String sql = """
                SELECT id FROM payment_orders WHERE provider = 'RAZORPAY' AND provider_order_id = ?
                  AND order_id = ? AND amount_in_paise = ? AND currency = ? FOR UPDATE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, order.providerOrderId());
            statement.setObject(2, order.receipt());
            statement.setLong(3, order.amountInPaise());
            statement.setString(4, order.currency());
            try (var rows = statement.executeQuery()) {
                return rows.next() ? rows.getObject(1, UUID.class) : null;
            }
        }
    }

    private boolean markProcessed(Connection connection, Claim claim) throws SQLException {
        String sql = """
                UPDATE webhook_events SET status = 'PROCESSED', locked_until = NULL, processed_at = ?,
                    updated_at = ?, last_error_code = NULL, version = version + 1
                WHERE id = ? AND version = ? AND status = 'PROCESSING' AND locked_until > ?
                """;
        try (var statement = connection.prepareStatement(sql)) {
            Timestamp now = Timestamp.from(clock.instant());
            statement.setTimestamp(1, now);
            statement.setTimestamp(2, now);
            statement.setObject(3, claim.id());
            statement.setLong(4, claim.version());
            statement.setTimestamp(5, now);
            return statement.executeUpdate() == 1;
        }
    }
}
