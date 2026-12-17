package in.byw.contributor.eligibility.adapter.web;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.eligibility.application.EligibilityLookup;
import in.byw.contributor.eligibility.application.PaymentEligibilityService;
import in.byw.contributor.eligibility.configuration.EligibilityConfiguration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentEligibilityTest {
    private final EligibilityConfiguration configuration = new EligibilityConfiguration();
    private final EligibilityLookup repository = mock(EligibilityLookup.class);

    @Test
    void rejectsProductionAndAnyProviderCredentialInContributor() {
        var production = new MockEnvironment();
        production.setActiveProfiles("sandbox", "production");
        assertThrows(IllegalStateException.class, () -> configuration.paymentEligibilityService(repository, mock(ContributorEvents.class), production));
        var credentials = new MockEnvironment().withProperty("RAZORPAY_KEY_ID", "disallowed");
        assertThrows(IllegalStateException.class, () -> configuration.paymentEligibilityService(repository, mock(ContributorEvents.class), credentials));
    }

    @Test
    void rejectsAmbiguousLookupsAndRequestsWithBodies() {
        var service = mock(PaymentEligibilityService.class);
        var controller = new PaymentEligibilityController(service, mock(ApiResponses.class));
        var request = new MockHttpServletRequest();
        assertThrows(ResponseStatusException.class, () -> controller.eligibility(request));
        request.addParameter("username", "creator01");
        request.addParameter("contributorId", UUID.randomUUID().toString());
        assertThrows(ResponseStatusException.class, () -> controller.eligibility(request));
        request.removeParameter("contributorId");
        request.addParameter("username", "creator02");
        assertThrows(ResponseStatusException.class, () -> controller.eligibility(request));
        request.setParameter("username", "creator01");
        request.setContent(new byte[]{1});
        assertThrows(ResponseStatusException.class, () -> controller.eligibility(request));
        verifyNoInteractions(service);
    }

    @Test
    void absentContributorNeverReturnsEligible() {
        var service = mock(PaymentEligibilityService.class);
        var controller = new PaymentEligibilityController(service, mock(ApiResponses.class));
        var request = new MockHttpServletRequest();
        request.setParameter("username", "creator01");
        when(service.find("creator01", null)).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> controller.eligibility(request)).getStatusCode().value());
    }

    @Test
    void retiredAllowlistCannotMakeContributorEligible() {
        UUID id = UUID.randomUUID();
        var environment = new MockEnvironment().withProperty("SANDBOX_ELIGIBLE_CONTRIBUTORS", id.toString());
        var service = configuration.paymentEligibilityService(repository, mock(ContributorEvents.class), environment);
        var candidate = new EligibilityLookup.Candidate(id, "creator01", "Fixture", "ACTIVE", null, null, null);
        when(repository.find("creator01", null)).thenReturn(Optional.of(candidate));
        var result = service.find("creator01", null).orElseThrow();
        assertFalse(result.eligible());
        assertNull(result.paymentAccountId());
        assertEquals("BANK_ACCOUNT_NOT_REGISTERED", result.reason());
    }
}
