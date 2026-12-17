package in.byw.order.creation.application;

import in.byw.order.application.Deadline;
import java.util.UUID;

public interface OrderGateway {
    record Eligibility(UUID contributorId, String username, String fullName, UUID paymentAccountId,
                       boolean eligible, String reason) {
        @Override public String toString() { return "Eligibility[redacted]"; }
    }
    record Checkout(String provider, String keyId, String providerOrderId, long amountInPaise, String currency) {}
    record Payment(UUID paymentOrderId, UUID orderId, String status, Checkout checkout, long paymentRevision) {}

    Eligibility eligibility(String username, String requestId, Deadline deadline);
    Eligibility eligibilityById(UUID contributorId, String requestId, Deadline deadline);
    Payment createPayment(OrderStore.CreatedOrder order, String requestId, Deadline deadline);
}
