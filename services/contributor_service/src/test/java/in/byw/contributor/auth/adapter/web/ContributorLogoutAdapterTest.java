package in.byw.contributor.auth.adapter.web;

import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.*;

class ContributorLogoutAdapterTest {
    private final ContributorLogoutAdapter service = new ContributorLogoutAdapter();

    @Test
    void invalidatesExistingSession() {
        HttpSession session = mock(HttpSession.class);

        service.logout(session);

        verify(session).invalidate();
    }

    @Test
    void missingSessionIsAnIdempotentNoOp() {
        assertDoesNotThrow(() -> service.logout(null));
    }

    @Test
    void concurrentSessionInvalidationIsAnIdempotentNoOp() {
        HttpSession session = mock(HttpSession.class);
        doThrow(new IllegalStateException("already invalidated")).when(session).invalidate();

        assertDoesNotThrow(() -> service.logout(session));
    }
}
