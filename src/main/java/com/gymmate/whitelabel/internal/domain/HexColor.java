package com.gymmate.whitelabel.internal.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Brand colours as hex strings. Settings accept {@code #RGB} or {@code #RRGGBB}, with the
 * {@code #} optional; clients receive the canonical uppercase {@code #RRGGBB}.
 */
public final class HexColor {

    /** A hex colour, {@code #} optional: what a brand colour field accepts on write. */
    public static final String REGEX = "#?(?:[0-9A-Fa-f]{3}|[0-9A-Fa-f]{6})";

    /** {@link #REGEX} or an empty string (an empty string clears the colour). */
    public static final String REGEX_OR_EMPTY = "^$|^" + REGEX + "$";

    private static final Pattern HEX = Pattern.compile(REGEX);

    private HexColor() {
    }

    /** True for {@code #RGB}, {@code RGB}, {@code #RRGGBB} and {@code RRGGBB}. */
    public static boolean isValid(String value) {
        return value != null && HEX.matcher(value).matches();
    }

    /**
     * The colour as uppercase {@code #RRGGBB} ({@code #RGB} is expanded), ignoring surrounding
     * whitespace; null when the value is missing or not a hex colour.
     */
    public static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (!isValid(trimmed)) {
            return null;
        }
        String hex = trimmed.startsWith("#") ? trimmed.substring(1) : trimmed;
        if (hex.length() == 3) {
            hex = new StringBuilder(6)
                    .append(hex.charAt(0)).append(hex.charAt(0))
                    .append(hex.charAt(1)).append(hex.charAt(1))
                    .append(hex.charAt(2)).append(hex.charAt(2))
                    .toString();
        }
        return "#" + hex.toUpperCase(Locale.ROOT);
    }
}
