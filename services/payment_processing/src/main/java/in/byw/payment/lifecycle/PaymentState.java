package in.byw.payment.lifecycle;

import in.byw.payment.creation.PaymentOrderRequest.Pricing;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;

record PaymentState(UUID orderId, UUID paymentOrderId, UUID contributorId, String providerOrderId,
                    String status, long revision, Pricing pricing, Instant expiresAt, boolean accountBound,
                    boolean pending, boolean unexpected, Set<String> failedPaymentIds, boolean definitive, boolean resumed,
                    Capture accepted, String acceptedProviderId, String verificationId, long discoveryVersion) {
    record Capture(UUID paymentId, String paymentStatus, boolean accepted, long amountInPaise,
                   String currency, Instant capturedAt) {}
    record Checkout(String provider, String keyId, String providerOrderId, long amountInPaise, String currency) {}
    record Status(UUID orderId, UUID paymentOrderId, UUID contributorId, String paymentStatus,
                  long paymentRevision, boolean retryAllowed, Checkout checkout, Capture acceptedPayment,
                  Pricing pricing, Instant expiresAt) {}
    record Retry(UUID paymentOrderId, UUID orderId, String paymentStatus, long paymentRevision,
                 Checkout checkout, Capture acceptedPayment) {}
    record Operation(UUID retryOperationId, UUID orderId, UUID paymentOrderId, String operationStatus) {}
    record Authorization(UUID contributorId, Pricing pricing, Long lastAppliedPaymentRevision, Instant expiresAt) {}

    String phase() {
        if (accepted != null) return "SUCCESSFUL";
        if (unexpected || status.equals("UNKNOWN") || status.equals("PAID")) return "UNKNOWN";
        if (!status.equals("CREATED")) return status.equals("FAILED") ? "FAILED" : "PROCESSING";
        if (pending || verificationId != null) return "PAYMENT_IN_PROGRESS";
        if (failedPaymentIds.isEmpty() || resumed) return "CHECKOUT_READY";
        return definitive ? "FAILED" : "PAYMENT_IN_PROGRESS";
    }

    Checkout checkout(String key) {
        return new Checkout("RAZORPAY", key, providerOrderId, pricing.totalPayableInPaise(), "INR");
    }

    boolean canConfirmFailure(List<PaymentEvidence> payments) {
        return !definitive && !resumed && verificationId == null && accepted == null
                && !pending && !unexpected && onlyFailures(payments);
    }

    boolean onlyFailures(List<PaymentEvidence> payments) {
        // The locked snapshot checks persisted failure times. Razorpay list results omit them.
        if (pending || payments.isEmpty() || payments.size() != failedPaymentIds.size()) return false;
        Set<String> remaining = new HashSet<>(failedPaymentIds);
        for (var payment : payments) {
            if (payment.status() != PaymentStatus.FAILED
                    || !remaining.remove(payment.providerPaymentId())
                    || !providerOrderId.equals(payment.providerOrderId())
                    || payment.amountInMinorUnits() != pricing.totalPayableInPaise()
                    || !"INR".equals(payment.currency())) return false;
        }
        return true;
    }
}
