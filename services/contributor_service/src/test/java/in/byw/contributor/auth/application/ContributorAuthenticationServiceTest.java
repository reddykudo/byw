package in.byw.contributor.auth.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.auth.adapter.crypto.Argon2PasswordHashing;
import in.byw.contributor.application.ContributorTransactions;
import java.util.function.Supplier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ContributorAuthenticationServiceTest {
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440003");
    private final ContributorCredentials repository = mock(ContributorCredentials.class);
    private final ContributorEvents events = mock(ContributorEvents.class);
    private final ContributorTransactions transactions = mock(ContributorTransactions.class);
    private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(16, 32, 1, 65536, 3);
    private ContributorAuthenticationService service;

    @BeforeEach
    void setUp() {
        when(transactions.executeLogin(any())).thenAnswer(invocation -> {
            Supplier<?> work = invocation.getArgument(0);
            return work.get();
        });
        when(transactions.executeAsContributor(eq(CONTRIBUTOR_ID), any())).thenAnswer(invocation -> {
            Supplier<?> work = invocation.getArgument(1);
            return work.get();
        });
        service = new ContributorAuthenticationService(repository, events,
                Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC),
                transactions, new Argon2PasswordHashing());
    }

    @Test
    void permitsInactiveContributorWithCorrectPassword() {
        when(repository.lockByEmail(any())).thenReturn(new ContributorCredentials.Credential(
                CONTRIBUTOR_ID, "INACTIVE", null, encoder.encode("correct horse battery staple"), 0, null, false));

        var contributor = service.login("member@example.test", "correct horse battery staple");

        assertEquals(CONTRIBUTOR_ID, contributor.contributorId());
        verify(repository).recordSuccessfulLogin(CONTRIBUTOR_ID);
        verify(repository, never()).recordFailedLogin(any(), any());
    }

    @Test
    void recordsWrongPasswordBeforeReturningGenericUnauthorized() {
        when(repository.lockByEmail(any())).thenReturn(new ContributorCredentials.Credential(
                CONTRIBUTOR_ID, "ACTIVE", null, encoder.encode("correct horse battery staple"), 0, null, false));

        assertThrows(ContributorFailure.Unauthenticated.class,
                () -> service.login("member@example.test", "incorrect password"));

        verify(repository).recordFailedLogin(eq(CONTRIBUTOR_ID), argThat(failure -> failure.attempts() == 1
                && failure.lockedUntil() == null));
        verify(repository, never()).recordSuccessfulLogin(any());
    }

    @Test
    void returnsSameUnauthorizedForUnknownEmailWithoutChangingCredentials() {
        when(repository.lockByEmail(any())).thenReturn(null);

        assertThrows(ContributorFailure.Unauthenticated.class,
                () -> service.login("member@example.test", "incorrect password"));

        verify(repository, never()).recordFailedLogin(any(), any());
        verify(repository, never()).recordSuccessfulLogin(any());
    }

    @Test
    void changesPasswordAndRevokesSessionsAfterVerifyingCurrentPassword() {
        when(repository.passwordHash(CONTRIBUTOR_ID)).thenReturn(encoder.encode("old correct password"));

        service.changePassword(CONTRIBUTOR_ID,
                new ContributorAuthenticationService.PasswordChange("old correct password",
                        "a different secure password"));

        verify(repository).updatePasswordAndRevokeSessions(eq(CONTRIBUTOR_ID), argThat(encodedPassword ->
                encoder.matches("a different secure password", encodedPassword)));
    }

    @Test
    void refusesPasswordChangeWhenCurrentPasswordIsWrong() {
        when(repository.passwordHash(CONTRIBUTOR_ID)).thenReturn(encoder.encode("old correct password"));

        assertThrows(ContributorFailure.Unauthenticated.class,
                () -> service.changePassword(CONTRIBUTOR_ID,
                        new ContributorAuthenticationService.PasswordChange("wrong password",
                                "a different secure password")));

        verify(repository, never()).updatePasswordAndRevokeSessions(any(), any());
    }

    @Test
    void refusesPasswordOutsideUnicodeCodePointBounds() {
        assertThrows(ContributorFailure.InvalidInput.class, () -> service.changePassword(CONTRIBUTOR_ID,
                new ContributorAuthenticationService.PasswordChange("old", "short")));
        String tooLong = "😀".repeat(129);
        assertThrows(ContributorFailure.InvalidInput.class, () -> service.changePassword(CONTRIBUTOR_ID,
                new ContributorAuthenticationService.PasswordChange("old", tooLong)));
        verifyNoInteractions(repository);
    }
}
