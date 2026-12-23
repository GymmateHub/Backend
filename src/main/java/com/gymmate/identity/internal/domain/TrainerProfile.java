package com.gymmate.identity.internal.domain;

import com.gymmate.shared.domain.HttpsUrl;
import com.gymmate.shared.exception.DomainException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a trainer tells members about themselves. Text is trimmed, a blank photo or bio is none,
 * and repeated list entries (ignoring case) keep their first place.
 */
public record TrainerProfile(String photoUrl, String bio, List<String> specializations, List<String> certifications) {

    public static final int MAX_BIO_LENGTH = 1000;
    public static final int MAX_SPECIALIZATIONS = 10;
    public static final int MAX_SPECIALIZATION_LENGTH = 50;
    public static final int MAX_CERTIFICATIONS = 20;
    public static final int MAX_CERTIFICATION_LENGTH = 100;

    /** @throws DomainException when a value breaks a rule */
    public static TrainerProfile of(String photoUrl, String bio, List<String> specializations,
                                    List<String> certifications) {
        String photo = trimmed(photoUrl);
        if (photo != null) {
            HttpsUrl.problemWith(photo).ifPresent(problem -> {
                throw invalid("profilePhotoUrl " + problem);
            });
        }
        String about = trimmed(bio);
        if (about != null && about.length() > MAX_BIO_LENGTH) {
            throw invalid("bio is longer than " + MAX_BIO_LENGTH + " characters");
        }
        return new TrainerProfile(photo, about,
                names("specializations", specializations, MAX_SPECIALIZATIONS, MAX_SPECIALIZATION_LENGTH),
                names("certifications", certifications, MAX_CERTIFICATIONS, MAX_CERTIFICATION_LENGTH));
    }

    private static List<String> names(String field, List<String> values, int maxCount, int maxLength) {
        if (values.size() > maxCount) {
            throw invalid(field + " holds at most " + maxCount + " entries; " + values.size() + " were sent");
        }
        Map<String, String> kept = new LinkedHashMap<>();
        for (int i = 0; i < values.size(); i++) {
            String name = trimmed(values.get(i));
            if (name == null) {
                throw invalid(field + "[" + i + "] is blank");
            }
            if (name.length() > maxLength) {
                throw invalid(field + "[" + i + "] is longer than " + maxLength + " characters");
            }
            kept.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
        }
        return List.copyOf(kept.values());
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static DomainException invalid(String message) {
        return new DomainException("INVALID_TRAINER_PROFILE", message);
    }
}
