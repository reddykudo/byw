package in.byw.payment.attempt;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import in.byw.payment.attempt.EvidenceFailure.EvidenceConflict;
import in.byw.payment.attempt.EvidenceFailure.MissingEventTime;

enum AttemptTransition {
    UNCHANGED, DISCOVERED, AUTHORIZED, FAILED, ACCEPTED, EXTRA_CAPTURE, WRONG_AMOUNT, WRONG_CURRENCY;

    record Aggregate(UUID id, UUID orderId, UUID contributorId, String providerOrderId, boolean paid,
                     long total, long appreciation, long commission, long entitlement, long fee, long tax,
                     Instant createdAt, Instant expiresAt, long revision) {}

    record Attempt(UUID id, UUID parentId, PaymentStatus status, long amount, String currency,
                   Instant capturedAt, long version) {}

    static AttemptTransition decide(Aggregate parent, Attempt previous, PaymentEvidence evidence, Instant now) {
        if (!parent.providerOrderId().equals(evidence.providerOrderId())) {
            throw new EvidenceConflict();
        }
        if (previous != null) {
            if (!previous.parentId().equals(parent.id()) || previous.amount() != evidence.amountInMinorUnits()
                    || !previous.currency().equals(evidence.currency())) {
                throw new EvidenceConflict();
            }
            if (previous.capturedAt() != null && evidence.capturedAt() != null
                    && !previous.capturedAt().equals(evidence.capturedAt().truncatedTo(ChronoUnit.MICROS))) {
                throw new EvidenceConflict();
            }
            if (previous.status() == PaymentStatus.CAPTURED || previous.status() == evidence.status()
                    || evidence.status() == PaymentStatus.PENDING) {
                return UNCHANGED;
            }
        }
        return switch (evidence.status()) {
            case PENDING -> DISCOVERED;
            case AUTHORIZED -> AUTHORIZED;
            case FAILED -> {
                requireVerifiedTime(evidence, evidence.failedAt(), parent.createdAt(), now);
                yield FAILED;
            }
            case CAPTURED -> capture(parent, evidence, now);
        };
    }

    private static AttemptTransition capture(Aggregate parent, PaymentEvidence evidence, Instant now) {
        if (!"INR".equals(evidence.currency())) {
            return WRONG_CURRENCY;
        }
        if (parent.total() != evidence.amountInMinorUnits()) {
            return WRONG_AMOUNT;
        }
        if (parent.paid()) {
            return EXTRA_CAPTURE;
        }
        // Expiry stops new checkout, but never invalidates verified money already received.
        requireVerifiedTime(evidence, evidence.capturedAt(), parent.createdAt(), now);
        return ACCEPTED;
    }

    private static void requireVerifiedTime(PaymentEvidence evidence, Instant time, Instant createdAt, Instant now) {
        if (time == null) {
            throw new MissingEventTime();
        }
        if (time.isBefore(createdAt) || time.isAfter(now)) {
            // A signed envelope outside the order window cannot establish a terminal time.
            if (evidence.timeSource() == PaymentEvidence.TimeSource.SIGNED_WEBHOOK_EVENT) {
                throw new MissingEventTime();
            }
            throw new EvidenceConflict();
        }
    }
}
