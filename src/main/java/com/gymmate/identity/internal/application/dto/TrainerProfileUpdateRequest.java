package com.gymmate.identity.internal.application.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Body of {@code PUT /api/trainers/user/{userId}/profile}. It replaces the whole profile. The
 * rules are in {@link com.gymmate.identity.internal.domain.TrainerProfile}.
 */
public record TrainerProfileUpdateRequest(
        String profilePhotoUrl,
        String bio,
        @NotNull(message = "specializations is required (send [] to clear them)")
        List<String> specializations,
        @NotNull(message = "certifications is required (send [] to clear them)")
        List<String> certifications) {
}
