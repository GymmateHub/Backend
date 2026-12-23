package com.gymmate.shared.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/** The rule for links to hosted images: an absolute {@code https} URL with a host. */
public final class HttpsUrl {

    /** What the image columns hold. */
    public static final int MAX_LENGTH = 500;

    private HttpsUrl() {
    }

    /** Why {@code url} (already trimmed) can't be stored, worded to follow the field's name; empty when it can. */
    public static Optional<String> problemWith(String url) {
        if (url == null || url.isBlank()) {
            return Optional.of("is blank");
        }
        if (url.length() > MAX_LENGTH) {
            return Optional.of("is longer than " + MAX_LENGTH + " characters");
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return Optional.of("is not a valid URL");
        }
        if (uri.getScheme() == null || !"https".equals(uri.getScheme().toLowerCase(Locale.ROOT))) {
            return Optional.of("must be an https:// URL");
        }
        // getHost() is null for authorities java.net.URI can't parse as a host name (an
        // underscore, for one), so any non-blank authority counts as a host.
        String authority = uri.getHost() != null ? uri.getHost() : uri.getRawAuthority();
        if (authority == null || authority.isBlank()) {
            return Optional.of("must be an https:// URL with a host");
        }
        return Optional.empty();
    }
}
