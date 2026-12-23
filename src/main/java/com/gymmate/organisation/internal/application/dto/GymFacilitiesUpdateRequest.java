package com.gymmate.organisation.internal.application.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Body of {@code PUT /api/gyms/{id}/facilities}: every facility the gym has, as catalog keys. It
 * replaces the stored list; {@code []} clears it. The rules are in
 * {@link com.gymmate.organisation.internal.domain.GymFacility}.
 */
public record GymFacilitiesUpdateRequest(
        @NotNull(message = "facilities is required (send [] to clear them)")
        List<String> facilities) {
}
