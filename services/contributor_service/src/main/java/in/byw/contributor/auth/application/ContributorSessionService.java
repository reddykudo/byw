package in.byw.contributor.auth.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorEvents.Step;
import in.byw.contributor.application.ContributorEvents.Policy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public class ContributorSessionService {
    public static final Duration LIFETIME = Duration.ofHours(24);
    private final ContributorEvents events;
    private final SessionAccess access;
    private final Clock clock;

    public ContributorSessionService(SessionAccess access, Clock clock, ContributorEvents events) {
        this.events = events;
        this.access = access;
        this.clock = clock;
    }

    public Instant absoluteExpiry() {
        return clock.instant().plus(LIFETIME);
    }

    public boolean isActive(UUID contributorId, Instant absoluteExpiresAt) {
        events.checking(Policy.SESSION_ACCESS);
        events.progress(Policy.SESSION_ACCESS, Step.CHECK_SESSION_EXPIRY);
        if (!absoluteExpiresAt.isAfter(clock.instant()) || !access.contributorMayUseSession(contributorId)) {
            events.progress(Policy.SESSION_ACCESS, Step.SESSION_UNAVAILABLE);
            return false;
        }
        events.validated(Policy.SESSION_ACCESS);
        return true;
    }

    public boolean permitsAccess(boolean mustChangePassword, boolean allowForcedPasswordChange) {
        events.progress(Policy.SESSION_ACCESS, Step.CHECK_ACCESS_RESTRICTION);
        return !mustChangePassword || allowForcedPasswordChange;
    }
}
