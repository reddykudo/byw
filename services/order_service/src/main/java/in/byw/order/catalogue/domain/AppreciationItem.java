package in.byw.order.catalogue.domain;

import java.util.UUID;
import java.util.regex.Pattern;

public record AppreciationItem(UUID id, String name, String icon, long priceInPaise) {
    private static final Pattern SINGLE_GRAPHEME = Pattern.compile("\\X");

    public AppreciationItem {
        if (id == null || id.version() != 4 || id.variant() != 2) {
            throw new IllegalStateException("Invalid catalogue identifier");
        }
        if (name == null || name.isBlank() || !name.equals(name.strip()) || name.codePointCount(0, name.length()) > 25) {
            throw new IllegalStateException("Invalid catalogue name");
        }
        if (!isSingleEmoji(icon)) throw new IllegalStateException("Invalid catalogue icon");
        if (priceInPaise <= 0 || priceInPaise % 100 != 0) {
            throw new IllegalStateException("Invalid catalogue price");
        }
    }

    private static boolean isSingleEmoji(String icon) {
        if (icon == null || icon.codePointCount(0, icon.length()) > 32 || !SINGLE_GRAPHEME.matcher(icon).matches()) {
            return false;
        }
        int first = icon.codePointAt(0);
        // Digits, # and * have the Unicode Emoji property but need a keycap sequence.
        if (first < 128) return icon.matches("[0-9#*]\\uFE0F?\\u20E3");
        return Character.isEmoji(first) && !Character.isEmojiModifier(first);
    }
}
