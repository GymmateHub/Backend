package com.gymmate.organisation.internal.domain;

import com.gymmate.shared.domain.HttpsUrl;
import com.gymmate.shared.exception.DomainException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The rules for a gym's photo gallery: an ordered list of image URLs that members see in the
 * app. Owners replace the whole list at once.
 *
 * <ul>
 *   <li>At most {@value #MAX_IMAGES} entries, counted as sent (duplicates included).</li>
 *   <li>Each entry is trimmed, must not be blank, must be at most {@value #MAX_URL_LENGTH}
 *       characters, and must be an absolute {@code https} URL with a host.</li>
 *   <li>Exact duplicates (after trimming) are dropped; the first occurrence keeps its place.</li>
 *   <li>An empty list clears the gallery.</li>
 * </ul>
 * A broken rule is a {@link DomainException}, which the API returns as a 400.
 */
public final class GymGallery {

    public static final int MAX_IMAGES = 12;
    public static final int MAX_URL_LENGTH = HttpsUrl.MAX_LENGTH;

    private GymGallery() {
    }

    /**
     * The gallery to store for {@code urls}: trimmed, validated and without duplicates.
     *
     * @throws DomainException when the list or one of its entries breaks a rule
     */
    public static List<String> normalise(List<String> urls) {
        if (urls == null) {
            throw new DomainException("INVALID_GALLERY", "galleryUrls is required (send [] to clear the gallery)");
        }
        if (urls.size() > MAX_IMAGES) {
            throw new DomainException("GALLERY_TOO_LARGE",
                    "A gallery holds at most " + MAX_IMAGES + " images; " + urls.size() + " were sent");
        }
        Set<String> kept = new LinkedHashSet<>();
        for (int i = 0; i < urls.size(); i++) {
            kept.add(validUrl(urls.get(i), i));
        }
        return List.copyOf(kept);
    }

    private static String validUrl(String raw, int index) {
        String url = raw == null ? null : raw.strip();
        HttpsUrl.problemWith(url).ifPresent(problem -> {
            throw new DomainException("INVALID_GALLERY_URL", "galleryUrls[" + index + "] " + problem);
        });
        return url;
    }
}
