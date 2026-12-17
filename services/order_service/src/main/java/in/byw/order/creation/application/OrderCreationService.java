package in.byw.order.creation.application;

import in.byw.order.application.Deadline;
import in.byw.order.catalogue.application.CatalogueFailure;
import in.byw.order.catalogue.application.PricePreviewService;
import in.byw.order.creation.application.CreationEvents.Step;
import in.byw.order.creation.domain.CreateOrderRequest;
import java.time.Instant;
import java.util.UUID;

public class OrderCreationService {
    private final CreationEvents events;
    private final OrderStore repository;
    private final FinalizationStore finalization;
    private final OrderGateway clients;
    private final PricePreviewService previews;
    private final OrderPreparation preparation;

    public OrderCreationService(OrderStore repository, FinalizationStore finalization,
                                OrderGateway clients, PricePreviewService previews, OrderPreparation preparation,
                                CreationEvents events) {
        this.events = events;
        this.repository = repository;
        this.finalization = finalization;
        this.clients = clients;
        this.previews = previews;
        this.preparation = preparation;
    }

    public record Contributor(String username, String fullName) {}
    public record Appreciation(UUID itemId, String name, String icon) {}
    public record OrderData(UUID orderId, Contributor contributor, Appreciation appreciation,
                     CreateOrderRequest.Pricing pricing, String status, OrderGateway.Checkout checkout,
                     Instant createdAt, Instant expiresAt) {}
    public record Outcome(OrderData order, boolean processing) {}

    public static final class Duplicate extends RuntimeException {
        private final OrderStore.Reservation reservation;

        public OrderStore.Reservation reservation() {
            return reservation;
        }

        public Duplicate(OrderStore.Reservation reservation) {
            this.reservation = reservation;
        }
    }

    public static final class Changed extends RuntimeException {
        private final PricePreviewService.Preview preview;

        public PricePreviewService.Preview preview() {
            return preview;
        }

        public Changed(PricePreviewService.Preview preview) {
            this.preview = preview;
        }
    }

    public Outcome create(UUID key, CreateOrderRequest request, String requestId, Deadline deadline) {
        events.record(Step.RESERVE_KEY);
        var reservation = repository.reserve(key);
        if (reservation.duplicate()) {
            events.record(Step.DUPLICATE);
            throw new Duplicate(reservation);
        }
        UUID orderId = UUID.randomUUID();
        OrderGateway.Eligibility contributor;
        OrderStore.CreatedOrder created;
        try {
            events.record(Step.CHECK_ELIGIBILITY);
            contributor = clients.eligibility(request.username(), requestId, deadline);
            if (!contributor.eligible() || contributor.paymentAccountId() == null) {
                throw unavailableContributor();
            }
            events.record(Step.REFRESH_PRICE);
            var preview = previews.preview(request.appreciationItemId(), requestId, deadline);
            var price = new CreateOrderRequest.Pricing(preview.priceInPaise(), preview.estimatedGatewayFeeInPaise(),
                    preview.estimatedGatewayTaxInPaise(), preview.totalPayableInPaise(), preview.currency());
            events.record(Step.COMPARE_PRICE);
            if (!price.equals(request.confirmedPricing())) {
                events.record(Step.PRICE_CHANGED);
                throw new Changed(preview);
            }
            events.record(Step.PROTECT_DETAILS);
            var details = preparation.encryptDetails(orderId, request);
            // The active account can change while pricing. Recheck before persisting the snapshot.
            events.record(Step.RECHECK_ACCOUNT);
            var current = clients.eligibilityById(contributor.contributorId(), requestId, deadline);
            if (!current.eligible() || !contributor.contributorId().equals(current.contributorId())
                    || !contributor.paymentAccountId().equals(current.paymentAccountId())) {
                throw unavailableContributor();
            }
            deadline.remaining();
            events.record(Step.CREATE_ORDER);
            created = repository.create(new OrderStore.Creation(reservation.id(), orderId,
                    contributor.contributorId(), contributor.paymentAccountId(), request, price, details, requestId));
        } catch (OrderStore.CatalogueChanged changed) {
            rejectReservation(reservation.id());
            events.record(Step.PRICE_CHANGED);
            throw new Changed(previews.preview(request.appreciationItemId(), requestId, deadline));
        } catch (Changed | CatalogueFailure.ItemUnavailable changed) {
            rejectReservation(reservation.id());
            throw changed;
        } catch (CreationFailure failure) {
            switch (failure.reason()) {
                case NOT_FOUND, CONTRIBUTOR_NOT_FOUND, CONFLICT -> rejectReservation(reservation.id());
                default -> { } // A transient failure may have an uncertain commit.
            }
            throw failure;
        }

        events.record(Step.ORDER_COMMITTED);
        events.record(Step.REQUEST_PAYMENT);
        var payment = clients.createPayment(created, requestId, deadline);
        events.record(Step.FINALIZE_ORDER);
        var state = finalization.finish(reservation.id(), orderId, payment, requestId);
        var item = created.item();
        var snapshot = created.snapshot();
        var data = new OrderData(orderId, new Contributor(contributor.username(), contributor.fullName()),
                new Appreciation(item.id(), item.name(), item.icon()), snapshot.pricing(), state.status(),
                state.checkout(), snapshot.createdAt(), snapshot.expiresAt());
        events.record(state.processing() ? Step.PROCESSING : Step.COMPLETED);
        return new Outcome(data, state.processing());
    }

    private CreationFailure unavailableContributor() {
        events.record(Step.ACCOUNT_UNAVAILABLE);
        return new CreationFailure(CreationFailure.Reason.CONTRIBUTOR_NOT_FOUND);
    }

    private void rejectReservation(UUID reservationId) {
        events.record(Step.REJECT_RESERVATION);
        finalization.failBeforeCreation(reservationId);
    }
}
