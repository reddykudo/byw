package in.byw.contributor.application;

import java.time.Duration;

public final class RequestDeadline {
    private final long end;

    public RequestDeadline(Duration duration) {
        end = System.nanoTime() + duration.toNanos();
    }

    public Duration remaining() {
        long remaining = end - System.nanoTime();
        if (remaining <= 0) {
            throw new ContributorFailure.DeadlineExceeded();
        }
        return Duration.ofNanos(remaining);
    }
}
