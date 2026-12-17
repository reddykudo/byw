package in.byw.payment.api;

import java.time.Duration;

// Five requests per second with a burst of 25, shared by all keys of one caller.
final class CallerBudget {
    private static final long COST = Duration.ofMillis(200).toNanos();
    private static final long CAPACITY = 25 * COST;
    private long available = CAPACITY;
    private long lastRefill = System.nanoTime();

    synchronized void consume(long now) {
        long elapsed = now - lastRefill;
        if (elapsed > 0) {
            available = Math.min(CAPACITY, available + Math.min(CAPACITY, elapsed));
            lastRefill = now;
        }
        if (available < COST) {
            throw new RateLimitExceeded(Duration.ofNanos(COST - available));
        }
        available -= COST;
    }
}
