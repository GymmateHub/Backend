package com.gymmate.directory.internal.application.dto;

import java.util.List;

/**
 * A gym in the directory's search results. Public: every field here is readable by anyone.
 *
 * @param code      the join code, which also addresses the gym's page
 * @param city      where people who join go; other locations are on the gym's page
 * @param locations how many locations the organisation has
 */
public record GymCard(
        String code,
        String name,
        String logoUrl,
        String photoUrl,
        String city,
        String state,
        String country,
        List<String> facilities,
        int locations) {
}
