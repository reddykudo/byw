package in.byw.order.creation.application;

import in.byw.order.api.RequestDeadline;
import in.byw.order.catalogue.application.PricePreviewService;
import in.byw.order.catalogue.domain.AppreciationItem;
import in.byw.order.creation.domain.CreateOrderRequest;
import in.byw.order.privacy.FieldEncryption;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderCreationServiceTest {
    private final OrderStore repository = mock(OrderStore.class);
    private final FinalizationStore finalization = mock(FinalizationStore.class);
    private final PricePreviewService previews = mock(PricePreviewService.class);
    private final OrderGateway clients = mock(OrderGateway.class);
    private final OrderPreparation preparation = new OrderPreparation(Clock.systemUTC(),
            new FieldEncryption(1, Map.of(1, new byte[32]))::encrypt);
    private final OrderCreationService service = new OrderCreationService(repository, finalization, clients, previews, preparation, mock(CreationEvents.class));
    private final UUID key = UUID.randomUUID();
    private final UUID reservation = UUID.randomUUID();
    private final UUID contributor = UUID.randomUUID();
    private final UUID paymentAccountId = UUID.randomUUID();
    private final UUID item = UUID.randomUUID();
    private final RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(30));
    private final CreateOrderRequest.Pricing price = new CreateOrderRequest.Pricing(10000, 205, 37, 10242, "INR");
    private final CreateOrderRequest request = new CreateOrderRequest("creator01", item, price, null, null);

    @BeforeEach
    void configure() {
        when(repository.reserve(key)).thenReturn(new OrderStore.Reservation(reservation, null, "PROCESSING", false));
        var approved = new OrderGateway.Eligibility(contributor, "creator01", "Fixture", paymentAccountId, true, null);
        when(clients.eligibility("creator01", "request", deadline)).thenReturn(approved);
        when(clients.eligibilityById(contributor, "request", deadline)).thenReturn(approved);
        when(previews.preview(item, "request", deadline))
                .thenReturn(new PricePreviewService.Preview(item, "Tea", "🍵", 10000, 205, 37, 10242, "INR"));
        when(repository.create(any())).thenAnswer(call -> {
            OrderStore.Creation creation = call.getArgument(0);
            return new OrderStore.CreatedOrder(creation.orderId(), creation.contributorId(), creation.paymentAccountId(),
                    new AppreciationItem(item, "Tea", "🍵", 10000), preparation.snapshot(request, price, 1000));
        });
    }

    @Test
    void duplicatesStopBeforeAnyExternalCall() {
        UUID existing = UUID.randomUUID();
        when(repository.reserve(key)).thenReturn(new OrderStore.Reservation(reservation, existing, "COMPLETED", true));
        var failure = assertThrows(OrderCreationService.Duplicate.class, () -> service.create(key, request, "request", deadline));
        assertEquals(existing, failure.reservation().orderId());
        verifyNoInteractions(clients, previews, finalization);
    }

    @Test
    void priceReductionRequiresNewConfirmationBeforeInsert() {
        when(previews.preview(item, "request", deadline))
                .thenReturn(new PricePreviewService.Preview(item, "Tea", "🍵", 9900, 205, 37, 10142, "INR"));
        assertThrows(OrderCreationService.Changed.class, () -> service.create(key, request, "request", deadline));
        verify(finalization).failBeforeCreation(reservation);
        verify(repository, never()).create(any());
        verify(clients, never()).createPayment(any(), any(), any());
    }

    @Test
    void paymentTimeoutPreservesCommittedOrderAndNeverRetries() {
        when(clients.createPayment(any(), eq("request"), same(deadline)))
                .thenThrow(new CreationFailure(CreationFailure.Reason.TIMEOUT));
        assertThrows(CreationFailure.class, () -> service.create(key, request, "request", deadline));
        var sequence = inOrder(repository, clients);
        sequence.verify(repository).reserve(key);
        sequence.verify(clients).eligibility("creator01", "request", deadline);
        sequence.verify(clients).eligibilityById(contributor, "request", deadline);
        sequence.verify(repository).create(argThat(order -> paymentAccountId.equals(order.paymentAccountId())));
        sequence.verify(clients).createPayment(any(), eq("request"), same(deadline));
        verifyNoMoreInteractions(clients);
        verifyNoInteractions(finalization);
    }

    @Test
    void honorsConcurrentSuccessWithoutReturningCheckout() {
        when(clients.createPayment(any(), any(), any())).thenAnswer(call -> {
            OrderStore.CreatedOrder order = call.getArgument(0);
            var checkout = new OrderGateway.Checkout("RAZORPAY", "rzp_test_fixture", "order_example", 10242, "INR");
            return new OrderGateway.Payment(UUID.randomUUID(), order.orderId(), "CREATED", checkout, 2);
        });
        when(finalization.finish(eq(reservation), any(), any(), eq("request")))
                .thenReturn(new FinalizationStore.FinalState("SUCCESSFUL", null, false));
        var result = service.create(key, request, "request", deadline);
        assertNull(result.order().checkout());
        assertEquals("SUCCESSFUL", result.order().status());
        assertFalse(result.processing());
    }

    @Test
    void ineligibleContributorStopsBeforePricingOrOrderCreation() {
        when(clients.eligibility("creator01", "request", deadline)).thenReturn(
                new OrderGateway.Eligibility(contributor, "creator01", "Fixture", null, false, "BANK_ACCOUNT_BLOCKED"));
        var failure = assertThrows(CreationFailure.class, () -> service.create(key, request, "request", deadline));
        assertEquals(CreationFailure.Reason.CONTRIBUTOR_NOT_FOUND, failure.reason());
        verifyNoInteractions(previews);
        verify(repository, never()).create(any());
        verify(clients, never()).createPayment(any(), any(), any());
        verify(finalization).failBeforeCreation(reservation);
    }

    @Test
    void replacementDuringPricingRequiresNewOrder() {
        when(clients.eligibilityById(contributor, "request", deadline)).thenReturn(
                new OrderGateway.Eligibility(contributor, "creator01", "Fixture", UUID.randomUUID(), true, null));
        var failure = assertThrows(CreationFailure.class, () -> service.create(key, request, "request", deadline));
        assertEquals(CreationFailure.Reason.CONTRIBUTOR_NOT_FOUND, failure.reason());
        verify(repository, never()).create(any());
        verify(clients, never()).createPayment(any(), any(), any());
        verify(finalization).failBeforeCreation(reservation);
    }
}
