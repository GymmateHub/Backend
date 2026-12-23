package com.gymmate.organisation.api.dto;

/** One organisation with what it uses and what its plan allows, for platform admins. */
public record OrganisationDetails(
        OrganisationInfo organisation,
        long gymCount,
        int maxGyms,
        long memberCount,
        int maxMembers,
        long staffCount,
        int maxStaff) {
}
