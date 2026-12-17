package in.byw.contributor.profile.application;

import java.util.List;
import java.util.UUID;

public record ContributorProfile(UUID contributorId, String fullName, String username, String email,
                          String primaryPhone, String secondaryPhone, String status, Category category,
                          String biography, String profilePictureUrl, List<SocialLink> socialLinks) {
    public record Category(String code, String name) {}
    public record SocialLink(String platform, String url, String displayName) {}
}
