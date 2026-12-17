package in.byw.payment.creation;

import java.time.Clock;
import java.util.UUID;
import in.byw.payment.api.RequestDeadline;
import in.byw.payment.provider.PaymentProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("sandbox & razorpay-test")
class PaymentCreationService {
    private final PaymentCreationRepository repository;
    private final PaymentProvider provider;
    private final Clock clock;
    private final String keyId;

    PaymentCreationService(PaymentCreationRepository repository, PaymentProvider provider, Clock clock,
                           @Value("${RAZORPAY_KEY_ID}") String keyId) {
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

    Result create(PaymentOrderRequest request, UUID key, String requestId, RequestDeadline deadline) {
        if (!request.orderId().equals(key)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (!clock.instant().isBefore(request.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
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
