package in.byw.payment.attempt;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("sandbox & razorpay-test")
class PaymentAttemptService implements PaymentEvidenceWriter {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentAttemptService.class);
    private final AttemptRepository attempts;
    private final CaptureRepository captures;
    private final Clock clock;

    PaymentAttemptService(AttemptRepository attempts, CaptureRepository captures, Clock clock) {
        this.attempts = attempts;
        this.captures = captures;
        this.clock = clock;
    }

    void apply(Connection connection, UUID paymentOrderId, PaymentEvidence evidence, String requestId)
            throws SQLException {
        apply(connection, paymentOrderId, evidence, requestId, "WEBHOOK");
    }

    @Override
    public void apply(Connection connection, UUID paymentOrderId, PaymentEvidence evidence, String requestId,
                      String source) throws SQLException {
        if (connection.getAutoCommit()) {
            throw new IllegalStateException("Payment evidence requires a transaction");
        }
        var parent = attempts.lockAggregate(connection, paymentOrderId);
        var prior = attempts.findAttempt(connection, evidence.providerPaymentId());
        Instant now = clock.instant();
        AttemptTransition transition;
        try {
            transition = AttemptTransition.decide(parent, prior, evidence, now);
        } catch (EvidenceFailure.MissingEventTime missing) {
            attempts.awaitEventTime(connection, paymentOrderId, evidence);
            LOG.atWarn().addKeyValue("status", evidence.status()).addKeyValue("source", source)
                    .log("payment_event_time_missing");
            throw missing;
        }
        if (transition == AttemptTransition.ACCEPTED || transition == AttemptTransition.FAILED) {
            attempts.resolveEventTime(connection, paymentOrderId, evidence);
        }
        LOG.atDebug().addKeyValue("transition", transition).addKeyValue("status", evidence.status())
                .log("payment_evidence_evaluated");
        if (transition == AttemptTransition.UNCHANGED) {
            if (evidence.status() == PaymentStatus.CAPTURED && evidence.charges().known()) {
                captures.adjustCharges(connection, parent, prior, evidence, now);
            }
            return;
        }
        boolean accepted = transition == AttemptTransition.ACCEPTED;
        UUID attemptId = attempts.save(connection, parent, prior, evidence, accepted, now);
        long revision = attempts.advance(connection, parent, accepted, now);
        String previousStatus = prior == null ? null : prior.status().name();
        Instant occurredAt = evidence.capturedAt() == null ? evidence.failedAt() : evidence.capturedAt();
        if (prior == null) {
            attempts.history(connection, source, paymentOrderId, attemptId, "PAYMENT_DISCOVERED",
                    null, evidence.status().name(), requestId, null, revision);
        } else if (prior.status() == PaymentStatus.FAILED) {
            attempts.history(connection, source, paymentOrderId, attemptId, "PAYMENT_LATE_RECOVERY",
                    null, null, requestId, occurredAt, revision);
        }
        if (evidence.status() != PaymentStatus.PENDING) {
            String type = "PAYMENT_" + evidence.status().name();
            attempts.history(connection, source, paymentOrderId, attemptId, type, previousStatus,
                    evidence.status().name(), requestId, occurredAt, revision, evidence.timeSource());
        }

        if (transition == AttemptTransition.FAILED) {
            captures.enqueueFailure(connection, parent, attemptId, evidence.failedAt(), revision, now);
        }
        if (evidence.status() != PaymentStatus.CAPTURED) {
            return;
        }
        captures.ledger(connection, parent, attemptId, evidence, accepted, source);
        String event = switch (transition) {
            case ACCEPTED -> "PAYMENT_ACCEPTED";
            case EXTRA_CAPTURE -> "DUPLICATE_CAPTURE_DETECTED";
            case WRONG_AMOUNT -> "PAYMENT_AMOUNT_MISMATCH";
            case WRONG_CURRENCY -> "PAYMENT_CURRENCY_MISMATCH";
            default -> throw new IllegalStateException("Invalid capture decision");
        };
        attempts.history(connection, source, paymentOrderId, attemptId, event, null, null, requestId, occurredAt, revision);
        if (!accepted) {
            LOG.atError().addKeyValue("transition", transition).log("unexpected_capture");
            return;
        }
        if (!evidence.capturedAt().isBefore(parent.expiresAt())) {
            LOG.atWarn().addKeyValue("operation", "PaymentAttemptService").log("Verified capture after checkout deadline");
        }
        attempts.history(connection, source, paymentOrderId, null, "PROVIDER_ORDER_PAID",
                "CREATED", "PAID", requestId, occurredAt, revision);
        captures.enqueueSuccess(connection, parent, attemptId, evidence.capturedAt(), revision, now);
    }
}
