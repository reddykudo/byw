package in.byw.order.events.domain;

import java.time.Instant;
import java.util.UUID;

public record PaymentEvent(UUID eventId, int eventVersion, String eventType, Instant occurredAt, UUID orderId,
                    UUID contributorId, UUID paymentOrderId, long paymentRevision, Data data) {
    public PaymentEvent {
        if (eventVersion != 1 || paymentRevision <= 0 || occurredAt == null || eventId == null
                || orderId == null || contributorId == null || paymentOrderId == null || data == null) {
            throw new IllegalArgumentException("Invalid payment event");
        }
        String expected = data instanceof Success ? "PAYMENT_SUCCESSFUL" : "PAYMENT_FAILED";
        if (!expected.equals(eventType)) throw new IllegalArgumentException("Mismatched event type");
    }

    public sealed interface Data permits Success, Failure {
        UUID paymentId();
    }

    public record Success(UUID paymentId, String paymentStatus, boolean accepted, long appreciationAmountInPaise,
                   long commissionAmountInPaise, long contributorEntitlementInPaise,
                   long estimatedGatewayFeeInPaise, long estimatedGatewayTaxInPaise,
                   long totalPaidInPaise, String currency, Instant capturedAt) implements Data {
        public Success {
            if (paymentId == null || !"CAPTURED".equals(paymentStatus) || !accepted || capturedAt == null
                    || !"INR".equals(currency) || appreciationAmountInPaise <= 0 || appreciationAmountInPaise % 100 != 0
                    || commissionAmountInPaise < 0 || contributorEntitlementInPaise <= 0
                    || estimatedGatewayFeeInPaise < 0 || estimatedGatewayTaxInPaise < 0
                    || appreciationAmountInPaise != Math.addExact(commissionAmountInPaise, contributorEntitlementInPaise)
                    || totalPaidInPaise != Math.addExact(appreciationAmountInPaise,
                        Math.addExact(estimatedGatewayFeeInPaise, estimatedGatewayTaxInPaise))) {
                throw new IllegalArgumentException("Invalid capture evidence");
            }
        }
    }

    public enum FailureCode { PAYMENT_DECLINED, PAYMENT_FAILED, OTHER }

    public record Failure(UUID paymentId, String paymentStatus, boolean accepted, FailureCode failureCode,
                   Instant failedAt, boolean definitiveFailure, boolean hasUnresolvedPayments,
                   boolean hasAcceptedPayment) implements Data {
        public Failure {
            if (paymentId == null || !"FAILED".equals(paymentStatus) || accepted || failureCode == null || failedAt == null) {
                throw new IllegalArgumentException("Invalid failure evidence");
            }
        }
    }
}
