package in.byw.contributor.profile.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorFailure;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicProfileServiceTest {
    private final PublicProfiles repository = mock(PublicProfiles.class);
    private final PublicProfileService service = new PublicProfileService(repository, mock(ContributorEvents.class));

    @BeforeEach
    void resetRepository() {
        reset(repository);
    }

    @Test
    void returnsRepositoryPublicProjectionForValidUsername() {
        var profile = new PublicProfile("creator01", "A Contributor", "/images/contributors/"
                + UUID.randomUUID() + ".webp", null, new PublicProfile.Category("ARTS", "Arts"), List.of());
        when(repository.findActive("creator01")).thenReturn(Optional.of(profile));

        assertEquals(profile, service.getActiveProfile("creator01"));
        verify(repository).findActive("creator01");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void returnsGenericNotFoundWhenProfileIsUnavailable() {
        when(repository.findActive("creator01")).thenReturn(Optional.empty());

        assertThrows(ContributorFailure.NotFound.class,
                () -> service.getActiveProfile("creator01"));

    }

    @Test
    void rejectsInvalidUsernamesBeforeRepositoryLookup() {
        for (String username : List.of("short", "UpperCase", "bad_name", "éxample1", "x".repeat(21))) {
            assertThrows(ContributorFailure.InvalidInput.class, () -> service.getActiveProfile(username));
        }
        verifyNoInteractions(repository);
    }
}
