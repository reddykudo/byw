package in.byw.contributor.auth.adapter.web;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.auth.application.ContributorSessionService;
import in.byw.contributor.auth.application.SessionAccess;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContributorSessionAdapterTest {
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440003");
    private static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");
    private final SessionAccess repository = mock(SessionAccess.class);
    private final ContributorSessionAdapter service = new ContributorSessionAdapter(
            new ContributorSessionService(repository, Clock.fixed(NOW, ZoneOffset.UTC), mock(ContributorEvents.class)));

    @BeforeEach
    void resetRepository() {
        reset(repository);
    }

    @Test
    void absentSessionIsUnauthenticatedWithoutDatabaseLookup() {
        assertFalse(service.isAuthenticated(null));
        verifyNoInteractions(repository);
    }

    @Test
    void expiredAbsoluteSessionIsInvalidatedWithoutDatabaseLookup() {
        HttpSession session = sessionWithExpiry(NOW);

        assertFalse(service.isAuthenticated(session));

        verify(session).invalidate();
        verifyNoInteractions(repository);
    }

    @Test
    void validSessionRechecksContributorStatus() {
        HttpSession session = sessionWithExpiry(NOW.plusSeconds(1));
        when(repository.contributorMayUseSession(CONTRIBUTOR_ID)).thenReturn(true);

        assertTrue(service.isAuthenticated(session));

        verify(repository).contributorMayUseSession(CONTRIBUTOR_ID);
        verify(session, never()).invalidate();
    }

    @Test
    void blockedOrDeletedContributorSessionIsInvalidated() {
        HttpSession session = sessionWithExpiry(NOW.plusSeconds(1));
        when(repository.contributorMayUseSession(CONTRIBUTOR_ID)).thenReturn(false);

        assertFalse(service.isAuthenticated(session));

        verify(session).invalidate();
    }

    @Test
    void databaseFailureIsNotReportedAsUnauthenticated() {
        HttpSession session = sessionWithExpiry(NOW.plusSeconds(1));
        when(repository.contributorMayUseSession(CONTRIBUTOR_ID))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        assertThrows(DataAccessResourceFailureException.class, () -> service.isAuthenticated(session));
        verify(session, never()).invalidate();
    }

    private static HttpSession sessionWithExpiry(Instant expiresAt) {
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute("contributorId")).thenReturn(CONTRIBUTOR_ID.toString());
        when(session.getAttribute("absoluteExpiresAt")).thenReturn(expiresAt);
        return session;
    }
}
