package com.gymmate.scheduling.api.dto;

import java.math.BigDecimal;

/** A class a gym teaches, as people who aren't members may see it. {@code category} may be null. */
public record ClassInfo(
        String name,
        String description,
        String category,
        Integer durationMinutes,
        BigDecimal price,
        String skillLevel,
        String imageUrl) {
}
