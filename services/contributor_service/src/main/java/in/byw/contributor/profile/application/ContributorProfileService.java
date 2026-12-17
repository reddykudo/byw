package in.byw.contributor.profile.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorEvents.Step;
import in.byw.contributor.application.ContributorEvents.Policy;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.ContributorTransactions;
import java.util.UUID;

public class ContributorProfileService {
    private final ContributorEvents events;
    private final ContributorProfiles repository;
    private final ProfileImages imageStorage;
    private final ContributorTransactions transactions;

    public ContributorProfileService(ContributorProfiles repository, ContributorEvents events,
                              ProfileImages imageStorage, ContributorTransactions transactions) {
        this.transactions = transactions;
        this.repository = repository;
        this.events = events;
        this.imageStorage = imageStorage;
    }

    public ContributorProfile getProfile(UUID contributorId) {
        events.checking(Policy.OWN_PROFILE);
        events.progress(Policy.OWN_PROFILE, Step.LOAD_OWN_PROFILE);
        ContributorProfile profile = repository.findActive(contributorId);
        if (profile == null) throw new ContributorFailure.Unauthenticated();
        events.validated(Policy.OWN_PROFILE);
        return profile;
    }

    public ContributorProfile update(UUID contributorId, ProfileUpdate changes) {
        events.checking(Policy.PROFILE_UPDATE);
        if (changes.changedFieldCount() == 0) throw new ContributorFailure.InvalidInput();
        return transactions.executeAsContributor(contributorId, () -> applyChanges(contributorId, changes));
    }

    private ContributorProfile applyChanges(UUID contributorId, ProfileUpdate changes) {
        events.progress(Policy.PROFILE_UPDATE, Step.LOCK_PROFILE);
        repository.lockContributor(contributorId);
        events.progress(Policy.PROFILE_UPDATE, Step.APPLY_PROFILE_FIELDS);
        if (changes.biographySupplied()) repository.updateBiography(contributorId, changes.biography());
        if (changes.secondaryPhoneSupplied()) updatePhone(contributorId, changes.secondaryPhone());
        if (changes.socialLinks() != null) repository.replaceSocialLinks(contributorId, changes.socialLinks());

        events.validated(Policy.PROFILE_UPDATE);
        events.progress(Policy.PROFILE_UPDATE, Step.CHECK_PICTURE_CHANGE);
        String pictureKey = changes.picture() == null ? null : imageStorage.store(changes.picture());
        // Register compensation before any subsequent SQL can fail.
        if (pictureKey != null) {
            events.progress(Policy.PROFILE_UPDATE, Step.REGISTER_IMAGE_CLEANUP);
            transactions.afterRollback(() -> imageStorage.discard(pictureKey));
            events.progress(Policy.PROFILE_UPDATE, Step.SAVE_PICTURE_REFERENCE);
            repository.updatePictureKey(contributorId, pictureKey);
        }
        events.progress(Policy.PROFILE_UPDATE, Step.REGISTER_COMMIT_EVENT);
        transactions.afterCommit(() -> events.profileUpdated(changes.changedFieldCount(), pictureKey != null));
        events.progress(Policy.PROFILE_UPDATE, Step.RELOAD_PROFILE);
        return getProfile(contributorId);
    }

    private void updatePhone(UUID contributorId, String secondaryPhone) {
        if (secondaryPhone == null) {
            events.progress(Policy.PROFILE_UPDATE, Step.CLEAR_SECONDARY_PHONE);
            repository.clearSecondaryPhone(contributorId);
            return;
        }
        events.progress(Policy.PROFILE_UPDATE, Step.COMPARE_CONTACTS);
        String primaryPhone = repository.primaryPhone(contributorId);
        if (primaryPhone.equals(secondaryPhone)) {
            throw new ContributorFailure.InvalidInput();
        }
        events.progress(Policy.PROFILE_UPDATE, Step.SAVE_SECONDARY_PHONE);
        repository.updateSecondaryPhone(contributorId, secondaryPhone);
    }
}
