package in.byw.order.lifecycle.application;

import in.byw.order.lifecycle.domain.Order;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

public interface LifecycleStore {
    record Reservation(UUID id, UUID orderId, String operation, String status, long version, Instant createdAt) {
        public boolean retry() { return "RETRY_PAYMENT".equals(operation); }
    }
    record EventKey(UUID id, String type, int version, byte[] hash) {}
    record Commit(Order order, boolean duplicate) {}

    Order read(UUID orderId);
    Reservation reserve(UUID key);
    void attach(Reservation reservation, Order expected);
    void close(Reservation reservation, String status);
    boolean duplicate(UUID orderId, EventKey key);
    // The decision runs under the order lock and must never call another service.
    Commit commit(UUID orderId, Reservation reservation, String outcome, EventKey event,
                  String requestId, UnaryOperator<Order> decision);
    List<Reservation> stale(Instant before, UUID after);
    List<UUID> due(Instant now, UUID after);
}
