package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.ClassReview;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** @param trainerRating required when the class had a trainer, ignored when it had none */
public record ReviewRequest(
    @NotNull(message = "Rate the gym") @Min(1) @Max(5) Integer gymRating,
    @Size(max = ClassReview.MAX_COMMENT) String gymComment,
    @Min(1) @Max(5) Integer trainerRating,
    @Size(max = ClassReview.MAX_COMMENT) String trainerComment
) {
}
