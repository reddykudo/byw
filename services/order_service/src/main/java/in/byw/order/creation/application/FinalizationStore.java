package in.byw.order.creation.application;

import java.util.UUID;

public interface FinalizationStore {
    record FinalState(String status, OrderGateway.Checkout checkout, boolean processing) {}

    void failBeforeCreation(UUID reservationId);
    FinalState finish(UUID reservationId, UUID orderId, OrderGateway.Payment payment, String requestId);
}
