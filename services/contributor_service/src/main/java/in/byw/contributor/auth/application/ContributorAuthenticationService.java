package in.byw.contributor.auth.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorEvents.Step;
import in.byw.contributor.application.ContributorEvents.Policy;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.auth.domain.LoginPolicy;
import in.byw.contributor.auth.domain.PasswordPolicy;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

public class ContributorAuthenticationService {
    private final ContributorEvents events;
    public record AuthenticatedContributor(UUID contributorId, boolean mustChangePassword) {}
    public record PasswordChange(String currentPassword, String newPassword) {}
    private final ContributorCredentials repository;
    private final PasswordHashing passwordEncoder;
    private final Clock clock;
    private final ContributorTransactions transactions;

    public ContributorAuthenticationService(ContributorCredentials repository,
                                     ContributorEvents events, Clock clock,
                                     ContributorTransactions transactions, PasswordHashing passwordEncoder) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
        this.transactions = transactions;
        this.passwordEncoder = passwordEncoder;
    }

    public AuthenticatedContributor login(String email, String password) {
        events.checking(Policy.LOGIN);
        if (email == null || password == null || email.strip().isEmpty()
                || email.strip().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 254
                || password.length() > 128 || !email.strip().contains("@")) {
            events.progress(Policy.LOGIN, Step.INPUT_REJECTED);
            throw new ContributorFailure.InvalidInput();
        }
        events.progress(Policy.LOGIN, Step.INPUT_ACCEPTED);
        // A denial must commit the failed attempt before the HTTP layer receives an error.
        LoginResult result = transactions.executeLogin(() -> verifyLogin(email, password));
        if (result == null || result.contributor() == null) {
            events.loginDenied();
            throw new ContributorFailure.Unauthenticated();
        }
        events.validated(Policy.LOGIN);
        events.loginSucceeded();
        return result.contributor();
    }

    private LoginResult verifyLogin(String email, String password) {
        events.progress(Policy.LOGIN, Step.LOCK_CREDENTIAL);
        ContributorCredentials.Credential credential = repository.lockByEmail(email);
        events.progress(Policy.LOGIN, Step.CHECK_ACCOUNT_ACCESS);
        Instant now = clock.instant();
        if (credential == null || !LoginPolicy.allowsLogin(
                credential.status(), credential.deletedAt(), credential.lockedUntil(), now)) {
            return LoginResult.failure();
        }
        events.progress(Policy.LOGIN, Step.VERIFY_PASSWORD);
        if (!passwordEncoder.matches(password, credential.passwordHash())) {
            events.progress(Policy.LOGIN, Step.RECORD_DENIAL);
            repository.recordFailedLogin(credential.contributorId(),
                    LoginPolicy.failedLogin(credential.failedLoginAttempts(), now));
            return LoginResult.failure();
        }
        events.progress(Policy.LOGIN, Step.RECORD_LOGIN);
        repository.recordSuccessfulLogin(credential.contributorId());
        return LoginResult.success(new AuthenticatedContributor(credential.contributorId(),
                credential.mustChangePassword()));
    }

    public void changePassword(UUID contributorId, PasswordChange change) {
        events.checking(Policy.PASSWORD_CHANGE);
        if (change == null || !PasswordPolicy.allowsChange(change.currentPassword(), change.newPassword())) {
            throw new ContributorFailure.InvalidInput();
        }
        transactions.executeAsContributor(contributorId, () -> {
            events.progress(Policy.PASSWORD_CHANGE, Step.PASSWORD_POLICY_ACCEPTED);
            replacePassword(contributorId, change);
            return null;
        });
    }

    private void replacePassword(UUID contributorId, PasswordChange change) {
        events.progress(Policy.PASSWORD_CHANGE, Step.LOCK_CREDENTIAL);
        String currentHash = repository.passwordHash(contributorId);
        events.progress(Policy.PASSWORD_CHANGE, Step.VERIFY_PASSWORD);
        if (currentHash == null || !passwordEncoder.matches(change.currentPassword(), currentHash)) {
            throw new ContributorFailure.Unauthenticated();
        }
        events.validated(Policy.PASSWORD_CHANGE);
        events.progress(Policy.PASSWORD_CHANGE, Step.UPDATE_PASSWORD_AND_SESSIONS);
        repository.updatePasswordAndRevokeSessions(contributorId, passwordEncoder.encode(change.newPassword()));
        events.progress(Policy.PASSWORD_CHANGE, Step.REGISTER_COMMIT_EVENT);
        transactions.afterCommit(events::passwordChanged);
    }

    private record LoginResult(AuthenticatedContributor contributor) {
        static LoginResult success(AuthenticatedContributor contributor) { return new LoginResult(contributor); }
        static LoginResult failure() { return new LoginResult(null); }
    }
}
