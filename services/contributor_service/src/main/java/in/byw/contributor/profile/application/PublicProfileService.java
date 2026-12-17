package in.byw.contributor.profile.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorEvents.Step;
import in.byw.contributor.application.ContributorEvents.Policy;
import in.byw.contributor.domain.ContributorUsername;
import in.byw.contributor.application.ContributorFailure;

public class PublicProfileService {
    private final ContributorEvents events;
    private final PublicProfiles repository;

    public PublicProfileService(PublicProfiles repository, ContributorEvents events) {
        this.events = events;
        this.repository = repository;
    }

    public PublicProfile getActiveProfile(String username) {
        events.checking(Policy.PUBLIC_PROFILE);
        events.progress(Policy.PUBLIC_PROFILE, Step.VALIDATE_USERNAME);
        if (!ContributorUsername.isValid(username)) {
            throw new ContributorFailure.InvalidInput();
        }
        events.progress(Policy.PUBLIC_PROFILE, Step.LOAD_PUBLIC_PROFILE);
        PublicProfile profile = repository.findActive(username)
                .orElseThrow(() -> new ContributorFailure.NotFound());
        events.validated(Policy.PUBLIC_PROFILE);
        return profile;
    }
}
