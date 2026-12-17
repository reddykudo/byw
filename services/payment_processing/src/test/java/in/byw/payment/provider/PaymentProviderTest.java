package in.byw.payment.provider;

import java.time.Duration;
import java.util.UUID;
import in.byw.payment.api.RequestDeadline;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PaymentProviderTest {
    private final FakePaymentProvider provider = new FakePaymentProvider();
    private final RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(10));
    private final PaymentProvider.OrderRequest request = new PaymentProvider.OrderRequest(UUID.randomUUID(), 10242, "INR");

    @Test
    void creationDoesNotInventAnAttemptOrGuaranteeReceiptIdempotency() {
        var first = provider.createOrder(request, deadline);
        assertTrue(first.matches(request));
        assertTrue(provider.listOrderPayments(first.providerOrderId(), deadline).isEmpty());
        var second = provider.createOrder(request, deadline);
        assertNotEquals(first.providerOrderId(), second.providerOrderId());
        assertEquals(first, provider.fetchOrder(first.providerOrderId(), deadline));
    }

    @Test
    void lostResponsePreservesRemoteOrder() {
        provider.loseNextCreationResponse();
        assertThrows(PaymentProvider.CreationUnknown.class, () -> provider.createOrder(request, deadline));
        assertEquals(1, provider.orderCount());
    }

    @Test
    void retainsMismatchedEvidenceWithoutInventingCaptureTime() {
        var order = provider.createOrder(request, deadline);
        var evidence = new PaymentProvider.PaymentEvidence("fixture_evidence", order.providerOrderId(),
                999, "USD", PaymentProvider.PaymentStatus.CAPTURED, null);
        provider.recordEvidence(evidence);
        assertEquals(evidence, provider.fetchPayment(evidence.providerPaymentId(), deadline));
        assertNull(provider.listOrderPayments(order.providerOrderId(), deadline).getFirst().capturedAt());
        assertThrows(PaymentProvider.EvidenceUnavailable.class, () -> provider.fetchPayment("absent", deadline));
    }
}
