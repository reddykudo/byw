package in.byw.contributor.profile.application;

import in.byw.contributor.profile.domain.SocialLinkPolicy;
import java.util.List;
import java.util.regex.Pattern;

public record PublicProfile(String username, String fullName, String profilePictureUrl, String biography,
                     Category category, List<SocialLink> socialLinks) {
    private static final Pattern PICTURE = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}[.]webp");

    public static boolean validPictureKey(String key) {
        return PICTURE.matcher(key).matches();
    }

    public static String pictureUrl(String key) {
        if (!validPictureKey(key)) {
            throw new IllegalStateException("Invalid profile picture key");
        }
        return "/images/contributors/" + key;
    }

    public record Category(String code, String name) {}

    public record SocialLink(String platform, String url, String displayName) {
        public SocialLink {
            SocialLinkPolicy.validate(platform, url);
        }
    }
}
