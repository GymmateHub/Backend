package com.gymmate.organisation.api.dto;

import java.time.LocalDateTime;

/**
 * The plan an organisation is on and what it allows, as decided by the billing module.
 *
 * @param expiresAt when the plan ends by itself; null when Stripe renews it
 */
public record OrganisationPlan(
        String name,
        String status,
        LocalDateTime expiresAt,
        Integer maxGyms,
        Integer maxMembers,
        Integer maxStaff) {
}
