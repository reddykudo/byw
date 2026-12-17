package in.byw.contributor.profile.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.ContributorTransactions;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContributorProfileServiceTest {
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440003");
    private final ContributorProfiles repository = mock(ContributorProfiles.class);
    private final ProfileImages imageStorage = mock(ProfileImages.class);
    private final ContributorProfileService service = new ContributorProfileService(repository,
            mock(ContributorEvents.class), imageStorage, mock(ContributorTransactions.class));

    @Test
    void returnsOnlyTheRequestedContributorsProfile() {
        var profile = new ContributorProfile(CONTRIBUTOR_ID, "Sample Contributor", "sample01",
                "sample@example.test", "+919876543210", null, "ACTIVE",
                new ContributorProfile.Category("ARTS", "Arts"), "Biography",
                "/images/contributors/550e8400-e29b-41d4-a716-446655440004.webp", List.of());
        when(repository.findActive(CONTRIBUTOR_ID)).thenReturn(profile);

        assertEquals(profile, service.getProfile(CONTRIBUTOR_ID));
        verify(repository).findActive(CONTRIBUTOR_ID);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void returnsUnauthorizedWhenContributorIsBlockedDeletedOrMissing() {
        when(repository.findActive(CONTRIBUTOR_ID)).thenReturn(null);

        assertThrows(ContributorFailure.Unauthenticated.class,
                () -> service.getProfile(CONTRIBUTOR_ID));

    }
}
