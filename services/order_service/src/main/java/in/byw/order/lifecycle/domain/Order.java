package in.byw.order.lifecycle.domain;

import in.byw.order.creation.domain.CreateOrderRequest.Pricing;
import java.time.Instant;
import java.util.UUID;

public record Order(UUID id, UUID contributorId, UUID paymentAccountId, UUID paymentOrderId,
                    UUID acceptedId, long revision, String status, Appreciation appreciation,
                    Amounts amounts, Instant createdAt, Instant expiresAt, Instant completedAt, long version,
                    boolean processing) {
    public record Appreciation(UUID itemId, String name) {}
    public record Amounts(long appreciationAmountInPaise, long commissionAmountInPaise,
                          long contributorEntitlementInPaise, long estimatedGatewayFeeInPaise,
                          long estimatedGatewayTaxInPaise, long totalPayableInPaise, String currency) {
        public Pricing publicPrice() {
            return new Pricing(appreciationAmountInPaise, estimatedGatewayFeeInPaise,
                    estimatedGatewayTaxInPaise, totalPayableInPaise, currency);
        }
    }

    public boolean paid() { return "SUCCESSFUL".equals(status); }
    public boolean expired(Instant now) { return !now.isBefore(expiresAt); }
    public boolean created() { return "CREATED".equals(status); }
    public boolean pending() { return "PAYMENT_PENDING".equals(status); }

    public Order advance(UUID association, long nextRevision, String nextStatus, UUID paymentId, Instant completion) {
        return new Order(id, contributorId, paymentAccountId, association, paymentId, nextRevision, nextStatus,
                appreciation, amounts, createdAt, expiresAt, completion, version + 1, processing);
    }
}
