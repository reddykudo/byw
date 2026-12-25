package in.byw.payment.webhook;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import java.time.Instant;

// The worker verifies both provider IDs before this decision. Never borrow an earlier event's
// timestamp when the API has moved on to another status.
record WebhookTiming(String status, long amount, String currency, Long eventSeconds, Instant receivedAt) {
    PaymentEvidence confirm(String eventType, PaymentEvidence payment, int clockSkewSeconds) {
        if (payment.timeSource() != null || eventSeconds == null || eventSeconds <= 0
                || eventSeconds > receivedAt.getEpochSecond() + clockSkewSeconds
                || amount != payment.amountInMinorUnits() || !payment.currency().equals(currency)) {
            return payment;
        }
        boolean capture = "payment.captured".equals(eventType) && "captured".equals(status)
                && payment.status() == PaymentStatus.CAPTURED;
        boolean failure = "payment.failed".equals(eventType) && "failed".equals(status)
                && payment.status() == PaymentStatus.FAILED;
        if (!capture && !failure) return payment;

        Instant eventAt = Instant.ofEpochSecond(eventSeconds);
        return new PaymentEvidence(payment.providerPaymentId(), payment.providerOrderId(), amount, currency,
                payment.status(), capture ? eventAt : null, failure ? eventAt : null, payment.charges(),
                PaymentEvidence.TimeSource.SIGNED_WEBHOOK_EVENT);
    }
}
