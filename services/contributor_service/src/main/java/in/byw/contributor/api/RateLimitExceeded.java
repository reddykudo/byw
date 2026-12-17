package in.byw.contributor.api;

import java.time.Duration;

public final class RateLimitExceeded extends RuntimeException {
    private final long retryAfterSeconds;

    public RateLimitExceeded(Duration delay) {
        if (!delay.isPositive()) {
            throw new IllegalArgumentException("Retry delay must be positive");
        }
        retryAfterSeconds = delay.getNano() == 0 ? delay.getSeconds() : Math.incrementExact(delay.getSeconds());
    }

    long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
