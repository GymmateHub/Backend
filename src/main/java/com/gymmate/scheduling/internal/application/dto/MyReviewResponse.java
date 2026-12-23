package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.ClassReview;

import java.util.UUID;

/** The member's own review of a class, as they wrote it. */
public record MyReviewResponse(
    UUID trainerId,
    Integer gymRating,
    String gymComment,
    Integer trainerRating,
    String trainerComment
) {
  public static MyReviewResponse from(ClassReview r) {
    return new MyReviewResponse(r.getTrainerId(), r.getGymRating(), r.getGymComment(), r.getTrainerRating(), r.getTrainerComment());
  }
}
