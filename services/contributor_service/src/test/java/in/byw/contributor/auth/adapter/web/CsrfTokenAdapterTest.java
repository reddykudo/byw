package in.byw.contributor.auth.adapter.web;

import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CsrfTokenAdapterTest {
    private final CsrfTokenAdapter service = new CsrfTokenAdapter();

    @Test
    void returnsBreachedMaskedValueAndKeepsRawValueOnlyInSession() {
        HttpSession session = mock(HttpSession.class);
        String raw = service.rotate(session);
        when(session.getAttribute(CsrfTokenAdapter.SESSION_ATTRIBUTE)).thenReturn(raw);

        String masked = service.getOrCreateMaskedToken(session);

        assertNotEquals(raw, masked);
        assertTrue(service.matches(raw, masked));
        assertFalse(service.matches(raw, raw));
    }

    @Test
    void masksDifferBetweenReadsAndRemainValidForTheSameSession() {
        HttpSession session = mock(HttpSession.class);
        String raw = service.rotate(session);
        when(session.getAttribute(CsrfTokenAdapter.SESSION_ATTRIBUTE)).thenReturn(raw);

        String first = service.getOrCreateMaskedToken(session);
        String second = service.getOrCreateMaskedToken(session);

        assertNotEquals(first, second);
        assertTrue(service.matches(raw, first));
        assertTrue(service.matches(raw, second));
    }

    @Test
    void rejectsMalformedAndWrongLengthTokens() {
        assertFalse(service.matches("bad", "not-base64!"));
        assertFalse(service.matches("YWJj", "YWJj"));
    }
}
