package com.gymmate.organisation.internal.application.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Body of {@code PUT /api/gyms/{id}/gallery}: the whole gallery, in display order. It replaces
 * the stored list; {@code []} clears it. The rules are in
 * {@link com.gymmate.organisation.internal.domain.GymGallery}.
 */
public record GymGalleryUpdateRequest(
        @NotNull(message = "galleryUrls is required (send [] to clear the gallery)")
        List<String> galleryUrls) {
}
