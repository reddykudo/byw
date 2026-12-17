package in.byw.order.creation.application;

import in.byw.order.catalogue.domain.AppreciationItem;
import in.byw.order.creation.domain.CreateOrderRequest;
import java.util.Optional;
import java.util.UUID;

public interface OrderStore {
    record Reservation(UUID id, UUID orderId, String status, boolean duplicate) {}
    record Creation(UUID reservationId, UUID orderId, UUID contributorId, UUID paymentAccountId,
                    CreateOrderRequest request,
                    CreateOrderRequest.Pricing quote, Optional<OrderPreparation.Details> details,
                    String requestId) {}
    record CreatedOrder(UUID orderId, UUID contributorId, UUID paymentAccountId,
                        AppreciationItem item, OrderPreparation.Snapshot snapshot) {}

    final class CatalogueChanged extends RuntimeException {}

    Reservation reserve(UUID key);
    CreatedOrder create(Creation creation);
}
