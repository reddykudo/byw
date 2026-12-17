package in.byw.payment.creation;

import java.time.Clock;
import java.util.UUID;
import in.byw.payment.application.Deadline;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

class PaymentCreationService {
    private final PaymentReservation repository;
    private final PaymentProvider provider;
    private final Clock clock;
    private final String keyId;

    PaymentCreationService(PaymentReservation repository, PaymentProvider provider, Clock clock,
                           String keyId) {
        if (!keyId.matches("rzp_test_[A-Za-z0-9]+")) {
            throw new IllegalStateException("Expected a Razorpay test key");
        }
        this.repository = repository;
        this.provider = provider;
        this.clock = clock;
        this.keyId = keyId;
    }

    record Checkout(String provider, String keyId, String providerOrderId, long amountInPaise, String currency) {}
    record Result(UUID paymentOrderId, UUID orderId, String status, Checkout checkout, long paymentRevision) {}

    Result create(PaymentOrderRequest request, UUID key, String requestId, Deadline deadline) {
        if (!request.orderId().equals(key)) {
            throw new PaymentFailure(INVALID_REQUEST);
        }
        if (!clock.instant().isBefore(request.expiresAt())) {
            throw new PaymentFailure(CONFLICT);
        }
        var providerRequest = new PaymentProvider.OrderRequest(key, request.pricing().totalPayableInPaise(), "INR");
        deadline.remaining();
        var claim = repository.reserveAndClaim(request, requestId);
        String providerOrderId = null;
        if (clock.instant().isBefore(request.expiresAt())) {
            try {
                var order = provider.createOrder(providerRequest, deadline);
                if (order.matches(providerRequest)) {
                    providerOrderId = order.providerOrderId();
                }
            } catch (PaymentProvider.CreationUnknown unknown) {
                // Never create again to recover an ambiguous response.
            }
        }
        long revision = repository.finish(claim, providerOrderId, requestId);
        if (providerOrderId == null) {
            return new Result(claim.paymentOrderId(), key, "UNKNOWN", null, revision);
        }
        Checkout checkout = null;
        if (clock.instant().isBefore(request.expiresAt())) {
            checkout = new Checkout("RAZORPAY", keyId, providerOrderId, providerRequest.amountInPaise(), "INR");
        }
        return new Result(claim.paymentOrderId(), key, "CREATED", checkout, revision);
    }
}
