package in.byw.contributor.auth.domain;

import java.time.Duration;
import java.time.Instant;

public final class LoginPolicy {
    private static final int FAILURE_LIMIT = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private LoginPolicy() {}

    public static boolean allowsLogin(String status, Instant deletedAt, Instant lockedUntil, Instant now) {
        return ("ACTIVE".equals(status) || "INACTIVE".equals(status)) && deletedAt == null
                && (lockedUntil == null || !lockedUntil.isAfter(now));
    }

    public record FailedLogin(int attempts, Instant failedAt, Instant lockedUntil) {}

    public static FailedLogin failedLogin(int previousAttempts, Instant now) {
        int attempts = previousAttempts >= FAILURE_LIMIT ? FAILURE_LIMIT : previousAttempts + 1;
        Instant lockedUntil = attempts == FAILURE_LIMIT ? now.plus(LOCK_DURATION) : null;
        return new FailedLogin(attempts, now, lockedUntil);
    }
}
