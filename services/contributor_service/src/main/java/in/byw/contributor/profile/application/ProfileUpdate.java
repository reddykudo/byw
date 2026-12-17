package in.byw.contributor.profile.application;

import in.byw.contributor.application.ContributorFailure.InvalidInput;
import in.byw.contributor.profile.domain.SocialLinkPolicy;
import java.util.List;

// An omitted scalar is unchanged. A supplied null clears it.
public record ProfileUpdate(boolean biographySupplied, String biography,
                     boolean secondaryPhoneSupplied, String secondaryPhone,
                     List<ContributorProfile.SocialLink> socialLinks, byte[] picture) {
    public ProfileUpdate {
        if (biography != null && biography.codePointCount(0, biography.length()) > 100) throw new InvalidInput();
        if (secondaryPhone != null && !secondaryPhone.matches("[+]91[6-9][0-9]{9}")) throw new InvalidInput();
        if (picture != null && picture.length > 5 * 1024 * 1024) throw new InvalidInput();
        if (socialLinks != null) {
            if (socialLinks.size() > 10) throw new InvalidInput();
            socialLinks = List.copyOf(socialLinks);
            for (var link : socialLinks) {
                String label = link.displayName();
                if (label != null && (label.isBlank() || label.length() > 50)) throw new InvalidInput();
                try {
                    SocialLinkPolicy.validate(link.platform(), link.url());
                } catch (IllegalArgumentException invalidLink) {
                    throw new InvalidInput();
                }
            }
        }
    }

    public int changedFieldCount() {
        int count = 0;
        if (biographySupplied) count++;
        if (secondaryPhoneSupplied) count++;
        if (socialLinks != null) count++;
        if (picture != null) count++;
        return count;
    }
}
