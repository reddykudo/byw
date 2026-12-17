package in.byw.contributor.auth.domain;

import java.util.Locale;
import java.util.Set;

public final class PasswordPolicy {
    private static final Set<String> COMMON_PASSWORDS = Set.of(
            "passwordpassword", "password1234567", "123456789012345", "qwertyuiopasdfg",
            "letmeinletmein1", "iloveyouiloveyou", "adminadminadmin");

    private PasswordPolicy() {}

    public static boolean allowsChange(String currentPassword, String newPassword) {
        if (currentPassword == null || newPassword == null || currentPassword.length() > 128) return false;
        int length = newPassword.codePointCount(0, newPassword.length());
        return length >= 15 && length <= 128 && !newPassword.equals(currentPassword)
                && !COMMON_PASSWORDS.contains(newPassword.toLowerCase(Locale.ROOT));
    }
}
