package in.byw.payment.creation;

import java.time.Instant;
import java.util.UUID;

public record PaymentOrderRequest(UUID orderId, UUID contributorId, UUID paymentAccountId,
                                  Pricing pricing, Instant expiresAt) {
    public PaymentOrderRequest {
        if (orderId == null || contributorId == null || paymentAccountId == null
                || pricing == null || expiresAt == null) {
            throw new IllegalArgumentException("Incomplete payment order");
        }
    }

    public record Pricing(long appreciationAmountInPaise, long commissionAmountInPaise,
                          long contributorEntitlementInPaise, long estimatedGatewayFeeInPaise,
                          long estimatedGatewayTaxInPaise, long totalPayableInPaise, String currency) {
        public Pricing {
            if (!"INR".equals(currency) || appreciationAmountInPaise <= 0 || appreciationAmountInPaise % 100 != 0
                    || commissionAmountInPaise < 0 || contributorEntitlementInPaise <= 0
                    || estimatedGatewayFeeInPaise < 0 || estimatedGatewayTaxInPaise < 0
                    || appreciationAmountInPaise != Math.addExact(commissionAmountInPaise, contributorEntitlementInPaise)
                    || totalPayableInPaise != Math.addExact(appreciationAmountInPaise,
                        Math.addExact(estimatedGatewayFeeInPaise, estimatedGatewayTaxInPaise))) {
                throw new IllegalArgumentException("Invalid payment snapshots");
            }
        }
    }
}
