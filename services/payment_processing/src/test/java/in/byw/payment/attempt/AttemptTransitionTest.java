package in.byw.payment.attempt;

import java.time.Instant;
import java.util.UUID;
import in.byw.payment.attempt.AttemptTransition.Aggregate;
import in.byw.payment.attempt.AttemptTransition.Attempt;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import in.byw.payment.webhook.WebhookEvidenceHandler.EvidenceConflict;
import in.byw.payment.webhook.WebhookEvidenceHandler.MissingEventTime;
import org.junit.jupiter.api.Test;

import static in.byw.payment.attempt.AttemptTransition.*;
import static org.junit.jupiter.api.Assertions.*;

class AttemptTransitionTest {
    private final Instant now = Instant.parse("2026-12-15T09:00:00Z");
    private final UUID parentId = UUID.randomUUID();

    private Aggregate aggregate(boolean paid) {
        return new Aggregate(parentId, UUID.randomUUID(), UUID.randomUUID(), "order_fixture", paid,
                10242, 10000, 1000, 9000, 205, 37, now.minusSeconds(3600), now.minusSeconds(1800), 2);
    }

    private Attempt previous(PaymentStatus status) {
        return new Attempt(UUID.randomUUID(), parentId, status, 10242, "INR",
                status == PaymentStatus.CAPTURED ? now : null, 1);
    }

    private PaymentEvidence capture(long amount, String currency, Instant at) {
        return new PaymentEvidence("pay_fixture", "order_fixture", amount, currency, PaymentStatus.CAPTURED, at);
    }

    @Test
    void checksEveryExistingAttemptTransitionIncludingLateRecovery() {
        var pending = new PaymentEvidence("pay_fixture", "order_fixture", 10242, "INR", PaymentStatus.PENDING, null);
        var authorized = new PaymentEvidence("pay_fixture", "order_fixture", 10242, "INR", PaymentStatus.AUTHORIZED, null);
        var failed = new PaymentEvidence("pay_fixture", "order_fixture", 10242, "INR", PaymentStatus.FAILED, null, now);
        for (PaymentStatus status : PaymentStatus.values()) {
            var parent = aggregate(status == PaymentStatus.CAPTURED);
            var prior = previous(status);
            assertEquals(UNCHANGED, decide(parent, prior, pending, now));
            assertEquals(switch (status) {
                case FAILED, PENDING -> AUTHORIZED;
                default -> UNCHANGED;
            }, decide(parent, prior, authorized, now));
            assertEquals(switch (status) {
                case AUTHORIZED, PENDING -> FAILED;
                default -> UNCHANGED;
            }, decide(parent, prior, failed, now));
            assertEquals(status == PaymentStatus.CAPTURED ? UNCHANGED : ACCEPTED,
                    decide(parent, prior, capture(10242, "INR", now), now));
        }
    }

    @Test
    void distinguishesUnrelatedCapturesFromReplayedEvidence() {
        var paid = aggregate(true);
        var evidence = capture(10242, "INR", now);
        assertEquals(UNCHANGED, decide(paid, previous(PaymentStatus.CAPTURED), evidence, now));
        assertEquals(EXTRA_CAPTURE, decide(paid, null, evidence, now));
        assertEquals(WRONG_AMOUNT, decide(aggregate(false), null, capture(1, "INR", null), now));
        assertEquals(WRONG_CURRENCY, decide(aggregate(false), null, capture(10242, "USD", null), now));
    }

    @Test
    void requiresVerifiedTimesButAllowsCaptureAfterCheckoutExpires() {
        var parent = aggregate(false);
        assertEquals(ACCEPTED, decide(parent, null, capture(10242, "INR", now), now));
        assertThrows(MissingEventTime.class, () -> decide(parent, null, capture(10242, "INR", null), now));
        assertThrows(EvidenceConflict.class, () -> decide(parent, null, capture(10242, "INR", now.plusSeconds(1)), now));
        assertThrows(EvidenceConflict.class, () -> decide(parent, null, capture(10242, "INR", now.minusSeconds(3601)), now));
        var failed = new PaymentEvidence("pay_fixture", "order_fixture", 10242, "INR", PaymentStatus.FAILED, null);
        assertThrows(MissingEventTime.class, () -> decide(parent, null, failed, now));
    }

    @Test
    void comparesRepeatedCaptureTimesAtDatabasePrecision() {
        var paid = aggregate(true);
        var prior = previous(PaymentStatus.CAPTURED);
        assertEquals(UNCHANGED, decide(paid, prior, capture(10242, "INR", now.plusNanos(999)), now.plusSeconds(1)));
        assertThrows(EvidenceConflict.class, () -> decide(paid, prior, capture(10242, "INR", now.minusSeconds(1)), now));
    }

    @Test
    void rejectsDifferentProviderOrderBeforeDiscoveringAttempt() {
        var foreign = new PaymentEvidence("pay_fixture", "order_other", 10242, "INR", PaymentStatus.CAPTURED, now);
        assertThrows(EvidenceConflict.class, () -> decide(aggregate(false), null, foreign, now));
    }

    @Test
    void rejectsAttemptsMovingBetweenParentsOrChangingVerifiedAmount() {
        var foreign = new Attempt(UUID.randomUUID(), UUID.randomUUID(), PaymentStatus.PENDING, 10242, "INR", null, 0);
        assertThrows(EvidenceConflict.class, () -> decide(aggregate(false), foreign, capture(10242, "INR", now), now));
        assertThrows(EvidenceConflict.class, () -> decide(aggregate(false), previous(PaymentStatus.AUTHORIZED),
                capture(100, "INR", now), now));
    }
}
