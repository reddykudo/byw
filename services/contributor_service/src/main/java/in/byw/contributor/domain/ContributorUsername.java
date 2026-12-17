package in.byw.contributor.domain;

import java.util.regex.Pattern;

public final class ContributorUsername {
    private static final Pattern FORMAT = Pattern.compile("[a-z0-9]{7,20}");

    private ContributorUsername() {}

    public static boolean isValid(String username) {
        return username != null && FORMAT.matcher(username).matches();
    }
}
