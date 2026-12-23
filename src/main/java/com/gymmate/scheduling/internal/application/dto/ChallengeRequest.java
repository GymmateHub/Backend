package com.gymmate.scheduling.internal.application.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** The details staff set, when creating a challenge and when editing one. */
public record ChallengeRequest(
    @NotBlank(message = "Title is required") @Size(max = 150) String title,
    @Size(max = 2000) String description,
    @Size(max = 50) String category,
    @NotNull(message = "Target number of classes is required") @Min(1) @Max(1000) Integer targetClasses,
    @NotNull(message = "Start date is required") LocalDate startDate,
    @NotNull(message = "End date is required") LocalDate endDate,
    @Min(0) @Max(1_000_000) Integer points
) {
}
