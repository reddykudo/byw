package in.byw.payment.creation;

import java.util.UUID;

interface PaymentReservation {
    record Claim(UUID paymentOrderId, long version) {}

    Claim reserveAndClaim(PaymentOrderRequest request, String requestId);
    long finish(Claim claim, String providerOrderId, String requestId);
}
