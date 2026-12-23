package com.gymmate.membership.api.dto;

import java.math.BigDecimal;

/**
 * A membership plan on sale, as people who aren't members may see it. {@code classCredits} is null
 * when classes are unlimited; {@code amenities} is the plan's JSON array.
 */
public record PlanInfo(
        String name,
        String description,
        BigDecimal price,
        String billingCycle,
        Integer durationMonths,
        Integer classCredits,
        Integer guestPasses,
        Integer trainerSessions,
        String amenities,
        boolean offPeakOnly,
        boolean featured) {
}
