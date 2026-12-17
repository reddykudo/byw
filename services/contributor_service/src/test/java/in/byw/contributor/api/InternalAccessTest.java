package in.byw.contributor.api;

import in.byw.contributor.application.RequestDeadline;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.*;

class InternalAccessTest {
    private static final String NAME = "ORDER_TO_CONTRIBUTOR_KEY";
    private static final String CURRENT = "a".repeat(43);
    private static final String PREVIOUS = "b".repeat(43);
    private static final String HEADER = "X-Internal-API-Key";
    private final MockEnvironment environment = new MockEnvironment()
            .withProperty(NAME, CURRENT).withProperty(NAME + "_PREVIOUS", PREVIOUS);
    private final InternalAccess access = new InternalAccess(environment, () -> 0L);

    private MockHttpServletRequest request(String... keys) {
        var request = new MockHttpServletRequest("GET", "/internal/v1/contributors/eligibility");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, request.getRequestURI());
        for (String key : keys) {
            request.addHeader(HEADER, key);
        }
        return request;
    }

    @Test
    void rejectsMissingUnknownDuplicateAndRevokedKeys() {
        for (var request : new MockHttpServletRequest[]{request(), request("x".repeat(43)),
                request(CURRENT, CURRENT), request(CURRENT + "," + PREVIOUS)}) {
            var failure = assertThrows(ResponseStatusException.class, () -> access.preHandle(request, null, null));
            assertEquals(401, failure.getStatusCode().value());
        }
        var rotated = new InternalAccess(new MockEnvironment().withProperty(NAME, CURRENT));
        assertThrows(ResponseStatusException.class, () -> rotated.preHandle(request(PREVIOUS), null, null));
    }

    @Test
    void deniesOtherRoutesEvenWithSpoofedCallerHeader() {
        var request = request(CURRENT);
        request.addHeader("X-Service-Name", "payment");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/internal/v1/unlisted");
        var failure = assertThrows(ResponseStatusException.class, () -> access.preHandle(request, null, null));
        assertEquals(403, failure.getStatusCode().value());
    }

    @Test
    void rotatingKeysShareTheCallerBudget() {
        for (int index = 0; index < 25; index++) {
            var request = request(index % 2 == 0 ? CURRENT : PREVIOUS);
            assertTrue(access.preHandle(request, null, null));
            assertTrue(((RequestDeadline) request.getAttribute(RequestDeadline.class.getName())).remaining().isPositive());
        }
        assertThrows(RateLimitExceeded.class, () -> access.preHandle(request(PREVIOUS), null, null));
    }

    @Test
    void greedyRefillUsesMonotonicTime() {
        var budget = new CallerBudget();
        long start = System.nanoTime();
        for (int index = 0; index < 25; index++) {
            budget.consume(start);
        }
        assertThrows(RateLimitExceeded.class, () -> budget.consume(start + TimeUnit.MILLISECONDS.toNanos(199)));
        budget.consume(start + TimeUnit.MILLISECONDS.toNanos(200));
        var expired = new RequestDeadline(Duration.ZERO);
        assertThrows(in.byw.contributor.application.ContributorFailure.DeadlineExceeded.class, expired::remaining);
    }

    @Test
    void refusesInvalidConfigurationWithoutPrintingKeys() {
        var failure = assertThrows(IllegalStateException.class,
                () -> new InternalAccess(environment.withProperty(NAME + "_PREVIOUS", CURRENT)));
        assertFalse(failure.getMessage().contains(CURRENT));
        assertThrows(IllegalStateException.class, () -> new InternalAccess(environment.withProperty(NAME, "short")));
        var sandbox = new MockEnvironment();
        sandbox.setActiveProfiles("sandbox");
        assertThrows(IllegalStateException.class, () -> new InternalAccess(sandbox));
    }

    @Test
    void operatorReviewRequiresIsolatedConfigurationAndDistinctKey() {
        var operator = new MockEnvironment().withProperty(NAME, CURRENT)
                .withProperty("OPERATOR_TO_CONTRIBUTOR_KEY", PREVIOUS)
                .withProperty("CONTRIBUTOR_OPERATOR_ID", "reviewer");
        operator.setActiveProfiles("sandbox", "production");
        assertThrows(IllegalStateException.class, () -> new InternalAccess(operator));
        operator.setActiveProfiles("sandbox");
        assertDoesNotThrow(() -> new InternalAccess(operator));
        operator.setProperty("OPERATOR_TO_CONTRIBUTOR_KEY", CURRENT);
        assertThrows(IllegalStateException.class, () -> new InternalAccess(operator));
        operator.setProperty("OPERATOR_TO_CONTRIBUTOR_KEY", "");
        assertThrows(IllegalStateException.class, () -> new InternalAccess(operator));
    }
}
