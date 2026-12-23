package com.gymmate.organisation.internal.domain;

import com.gymmate.shared.exception.DomainException;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The facilities a gym can list for members (its zones, courts, wellness and amenities, not its
 * equipment inventory): a fixed catalog so every location of an organisation names them the same
 * way and the member app can draw an icon for each. Owners tick them per gym on the dashboard
 * (Settings → Facilities); the API sends each as its {@link #key()}, in this order.
 *
 * <p>The dashboard's {@code FACILITY_GROUPS} and the member app's {@code Facility} enum mirror
 * these keys. Add new ones at the end of their group and in both clients; the app shows a key it
 * doesn't know yet as its words ("steam_bath" as "Steam bath").
 */
public enum GymFacility {
    // Training
    GYM_FLOOR,
    CARDIO,
    FUNCTIONAL_TRAINING,
    CIRCUIT_TRAINING,
    INDOOR_CYCLING,
    ROWING,
    TRX_ROOM,
    KINESIS_ROOM,
    GROUP_EXERCISE_HALL,
    INDOOR_RUNNING_TRACK,
    PERSONAL_TRAINING,
    BODY_COMPOSITION_ANALYSIS,
    // Sports
    SWIMMING_POOL,
    BASKETBALL,
    FOOTBALL,
    VOLLEYBALL,
    SQUASH,
    TABLE_TENNIS,
    BILLIARDS,
    // Wellness
    SAUNA,
    STEAM_BATH,
    HOT_JACUZZI,
    COLD_JACUZZI,
    // Comfort
    CHANGING_ROOMS,
    SHOWERS,
    LOCKERS,
    TOWELS,
    SWIMSUIT_DRYER,
    WIFI,
    LIBRARY,
    CAFE,
    // Access and services
    PARKING,
    PRAYER_ROOM,
    CHILDCARE,
    WOMEN_ONLY_AREA,
    STEP_FREE_ACCESS;

    /** The facility as the API sends it: {@code "steam_bath"}. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The facilities to store for {@code keys}: each trimmed and matched case-insensitively,
     * duplicates dropped, in catalog order. An empty list clears them.
     *
     * @throws DomainException when the list is missing or an entry is blank or not in the catalog
     */
    public static List<String> normalise(List<String> keys) {
        if (keys == null) {
            throw new DomainException("INVALID_FACILITIES", "facilities is required (send [] to clear them)");
        }
        Set<GymFacility> kept = EnumSet.noneOf(GymFacility.class);
        for (int i = 0; i < keys.size(); i++) {
            kept.add(parse(keys.get(i), i));
        }
        return kept.stream().map(GymFacility::key).toList();
    }

    private static GymFacility parse(String raw, int index) {
        String position = "facilities[" + index + "]";
        if (raw == null || raw.isBlank()) {
            throw new DomainException("INVALID_FACILITY", position + " is blank");
        }
        String key = raw.strip().toLowerCase(Locale.ROOT);
        for (GymFacility facility : values()) {
            if (facility.key().equals(key)) {
                return facility;
            }
        }
        throw new DomainException("INVALID_FACILITY", position + " is not a known facility");
    }
}
