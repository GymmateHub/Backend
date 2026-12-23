package com.gymmate.organisation.api.dto;

import java.util.List;
import java.util.UUID;

/**
 * An organisation whose owner listed it in the public directory.
 *
 * @param code  the join code
 * @param gyms  its active gyms, oldest first and never empty: people who join go to the first
 */
public record DirectoryEntry(UUID organisationId, String code, List<Gym> gyms) {

    /**
     * A gym's details that may be public. The gym's own contact email and phone are left out on
     * purpose: for a gym created at sign-up they are the owner's login email and phone.
     */
    public record Gym(
            UUID id,
            String name,
            String description,
            String street,
            String city,
            String state,
            String postalCode,
            String country,
            String website,
            String logoUrl,
            String currency,
            String businessHours,
            List<String> galleryUrls,
            List<String> facilities) {
    }
}
