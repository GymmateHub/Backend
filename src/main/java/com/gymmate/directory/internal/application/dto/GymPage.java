package com.gymmate.directory.internal.application.dto;

import com.gymmate.identity.api.dto.TeamTrainer;
import com.gymmate.membership.api.dto.PlanInfo;
import com.gymmate.scheduling.api.dto.ClassInfo;

import java.util.List;

/**
 * A listed gym's page. Public: every field here is readable by anyone, so it holds no internal
 * ids, and the contacts are the ones the owner chose to show under Branding.
 *
 * @param location       where people who join go; classes and plans are this location's
 * @param otherLocations the organisation's other active gyms
 */
public record GymPage(
        String code,
        String name,
        String logoUrl,
        String primaryColor,
        String secondaryColor,
        String supportEmail,
        String supportPhone,
        Location location,
        List<Location> otherLocations,
        List<ClassInfo> classes,
        List<PlanInfo> plans,
        List<TeamTrainer> trainers) {

    /** {@code businessHours} is the dashboard's JSON. */
    public record Location(
            String name,
            String description,
            String street,
            String city,
            String state,
            String postalCode,
            String country,
            String website,
            String currency,
            String businessHours,
            List<String> galleryUrls,
            List<String> facilities) {
    }
}
