package in.byw.contributor.profile.domain;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

public final class SocialLinkPolicy {
    private SocialLinkPolicy() {}

    public static void validate(String platform, String url) {
        URI address;
        try {
            address = URI.create(url);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid social link");
        }
        if (!"https".equals(address.getScheme()) || address.getHost() == null
                || address.getRawUserInfo() != null || (address.getPort() != -1 && address.getPort() != 443)
                || !allowedHost(platform, address.getHost().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Invalid social link");
        }
    }

    private static boolean allowedHost(String platform, String host) {
        String domain = host.startsWith("www.") ? host.substring(4) : host;
        return switch (platform) {
            case "YOUTUBE" -> Set.of("youtube.com", "youtu.be").contains(domain);
            case "INSTAGRAM" -> domain.equals("instagram.com");
            case "FACEBOOK" -> domain.equals("facebook.com");
            case "LINKEDIN" -> domain.equals("linkedin.com");
            case "X" -> domain.equals("x.com") || domain.equals("twitter.com");
            case "GITHUB" -> domain.equals("github.com");
            case "WEBSITE" -> domain.matches("[a-z0-9.-]+[.][a-z]{2,63}");
            default -> false;
        };
    }
}
