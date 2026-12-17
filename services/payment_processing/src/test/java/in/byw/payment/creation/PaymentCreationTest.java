package in.byw.payment.creation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import in.byw.payment.api.RequestDeadline;
import in.byw.payment.provider.PaymentProvider;
import org.junit.jupiter.api.Test;
import in.byw.payment.application.PaymentFailure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentCreationTest {
    private final PaymentCreationRepository repository = mock(PaymentCreationRepository.class);
    private final PaymentProvider provider = mock(PaymentProvider.class);
    private final Instant now = Instant.parse("2026-12-15T00:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final PaymentCreationService service = new PaymentCreationService(repository, provider, clock, "rzp_test_fixture");
    private final RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(15));
    private final UUID order = UUID.randomUUID();
    private final PaymentOrderRequest.Pricing price = new PaymentOrderRequest.Pricing(10000, 1000, 9000, 205, 37, 10242, "INR");
    private final PaymentOrderRequest request = new PaymentOrderRequest(order, UUID.randomUUID(), UUID.randomUUID(), price, now.plusSeconds(1800));
    private final PaymentCreationRepository.Claim claim = new PaymentCreationRepository.Claim(UUID.randomUUID(), 1);

    @Test
    void requiresCommittedClaimBeforeProviderAndFinalizesBeforeCheckout() {
        when(repository.reserveAndClaim(request, "request")).thenReturn(claim);
        when(provider.createOrder(any(), same(deadline))).thenReturn(
                new PaymentProvider.ProviderOrder("order_fixture", order, 10242, "INR"));
        when(repository.finish(claim, "order_fixture", "request")).thenReturn(2L);
        var result = service.create(request, order, "request", deadline);
        assertEquals(2, result.paymentRevision());
        assertEquals("order_fixture", result.checkout().providerOrderId());
        var sequence = inOrder(repository, provider);
        sequence.verify(repository).reserveAndClaim(request, "request");
        sequence.verify(provider).createOrder(eq(new PaymentProvider.OrderRequest(order, 10242, "INR")), same(deadline));
        sequence.verify(repository).finish(claim, "order_fixture", "request");
    }

    @Test
    void ambiguousResultNeverTriggersSecondCreate() {
        when(repository.reserveAndClaim(request, "request")).thenReturn(claim);
        when(provider.createOrder(any(), any())).thenThrow(new PaymentProvider.CreationUnknown());
        var result = service.create(request, order, "request", deadline);
        assertEquals("UNKNOWN", result.status());
        assertNull(result.checkout());
        verify(repository).finish(claim, null, "request");
        verify(provider, times(1)).createOrder(any(), any());
    }

    @Test
    void mismatchNeverEnablesCheckout() {
        when(repository.reserveAndClaim(request, "request")).thenReturn(claim);
        when(provider.createOrder(any(), any())).thenReturn(
                new PaymentProvider.ProviderOrder("order_fixture", UUID.randomUUID(), 10242, "INR"));
        assertNull(service.create(request, order, "request", deadline).checkout());
        verify(repository).finish(claim, null, "request");
    }

    @Test
    void rejectsWrongKeyDeadlineEqualityAndNonTestCredentials() {
        assertThrows(PaymentFailure.class, () -> service.create(request, UUID.randomUUID(), "request", deadline));
        var expired = new PaymentOrderRequest(order, request.contributorId(), request.paymentAccountId(), price, now);
        assertThrows(PaymentFailure.class, () -> service.create(expired, order, "request", deadline));
        assertThrows(IllegalStateException.class, () -> new PaymentCreationService(repository, provider, clock, "invalid"));
        verifyNoInteractions(repository, provider);
    }
}
