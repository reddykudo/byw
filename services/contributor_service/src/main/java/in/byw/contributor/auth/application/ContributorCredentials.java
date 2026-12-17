package in.byw.contributor.auth.application;

import in.byw.contributor.auth.domain.LoginPolicy.FailedLogin;
import java.time.Instant;
import java.util.UUID;

public interface ContributorCredentials {
    record Credential(UUID contributorId, String status, Instant deletedAt, String passwordHash,
                      int failedLoginAttempts, Instant lockedUntil, boolean mustChangePassword) {}

    Credential lockByEmail(String email);

    void recordFailedLogin(UUID contributorId, FailedLogin failure);

    void recordSuccessfulLogin(UUID contributorId);

    String passwordHash(UUID contributorId);

    void updatePasswordAndRevokeSessions(UUID contributorId, String encodedPassword);
}
