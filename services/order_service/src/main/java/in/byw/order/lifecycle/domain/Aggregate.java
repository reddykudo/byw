package in.byw.order.lifecycle.domain;

import in.byw.order.creation.application.OrderGateway.Checkout;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record Aggregate(UUID orderId, UUID paymentOrderId, UUID contributorId, String paymentStatus,
                        long paymentRevision, Boolean retryAllowed, Checkout checkout,
                        Capture acceptedPayment, Order.Amounts pricing, Instant expiresAt) {
    public record Capture(UUID paymentId, String paymentStatus, boolean accepted, long amountInPaise,
                          String currency, Instant capturedAt) {}
    private static final Set<String> STATES = Set.of("NOT_STARTED", "PROCESSING", "CHECKOUT_READY",
            "PAYMENT_IN_PROGRESS", "FAILED", "SUCCESSFUL", "UNKNOWN");

    public boolean retryableState() {
        return "NOT_STARTED".equals(paymentStatus) || "FAILED".equals(paymentStatus);
    }

    public boolean matches(Order order) {
        if (!order.id().equals(orderId) || paymentOrderId == null || !order.contributorId().equals(contributorId)
                || (order.paymentOrderId() != null && !order.paymentOrderId().equals(paymentOrderId))
                || !order.amounts().equals(pricing) || !order.expiresAt().equals(expiresAt)
                || paymentRevision <= 0 || paymentStatus == null || !STATES.contains(paymentStatus)
                || retryAllowed == null || (retryAllowed && !retryableState())) return false;
        if (checkout != null && (!"CHECKOUT_READY".equals(paymentStatus)
                || !validCheckout(checkout, pricing.totalPayableInPaise()))) return false;
        if (acceptedPayment == null) return !"SUCCESSFUL".equals(paymentStatus);
        return "SUCCESSFUL".equals(paymentStatus) && acceptedPayment.accepted()
                && "CAPTURED".equals(acceptedPayment.paymentStatus()) && acceptedPayment.paymentId() != null
                && acceptedPayment.amountInPaise() == pricing.totalPayableInPaise()
                && "INR".equals(acceptedPayment.currency()) && acceptedPayment.capturedAt() != null
                && !acceptedPayment.capturedAt().isBefore(order.createdAt());
    }

    public static boolean validCheckout(Checkout checkout, long total) {
        return checkout != null && "RAZORPAY".equals(checkout.provider()) && "INR".equals(checkout.currency())
                && checkout.amountInPaise() == total && checkout.keyId() != null
                && checkout.keyId().matches("rzp_test_[A-Za-z0-9]+") && checkout.providerOrderId() != null
                && checkout.providerOrderId().matches("order_[A-Za-z0-9]{1,94}");
    }
}
