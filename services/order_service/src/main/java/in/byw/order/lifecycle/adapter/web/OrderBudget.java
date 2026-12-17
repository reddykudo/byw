package in.byw.order.lifecycle.adapter.web;

import in.byw.order.api.RateLimitExceeded;
import in.byw.order.lifecycle.application.OrderProblem;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.UUID;

final class OrderBudget {
    private record Key(UUID orderId, String address) {}
    private record Bucket(long lastUsed, long available) {}
    private final LinkedHashMap<Key, Bucket> buckets = new LinkedHashMap<>(128, 0.75f, true);
    private final long cost;
    private static final long TTL = Duration.ofMinutes(10).toNanos();

    OrderBudget(int perMinute) {
        cost = Duration.ofMinutes(1).toNanos() / perMinute;
    }

    synchronized void consume(UUID orderId, String address, long now) {
        while (!buckets.isEmpty() && now - buckets.firstEntry().getValue().lastUsed() >= TTL) {
            buckets.pollFirstEntry();
        }
        Key key = new Key(orderId, address);
        Bucket previous = buckets.get(key);
        if (previous == null && buckets.size() >= 100000) throw OrderProblem.unavailable();
        long available = previous == null ? 5 * cost
                : Math.min(5 * cost, previous.available() + Math.max(0, now - previous.lastUsed()));
        buckets.put(key, new Bucket(now, available >= cost ? available - cost : available));
        if (available < cost) throw new RateLimitExceeded(Duration.ofNanos(cost - available));
    }
}
