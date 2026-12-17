package in.byw.contributor.profile.application;

import java.util.List;
import java.util.UUID;

public interface ContributorProfiles {
    ContributorProfile findActive(UUID contributorId);

    void lockContributor(UUID contributorId);

    void updateBiography(UUID contributorId, String biography);

    void updatePictureKey(UUID contributorId, String pictureKey);

    void updateSecondaryPhone(UUID contributorId, String secondaryPhone);

    String primaryPhone(UUID contributorId);

    void clearSecondaryPhone(UUID contributorId);

    void replaceSocialLinks(UUID contributorId, List<ContributorProfile.SocialLink> links);
}
