package com.gymmate.scheduling.internal.application.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Reviews as staff read them, hidden comments included. */
public record StaffReviewPage(List<Item> reviews, boolean hasMore) {

  public record Item(
      UUID id,
      UUID memberId,
      String memberName,
      String className,
      LocalDateTime classStartTime,
      UUID trainerId,
      Integer gymRating,
      String gymComment,
      Integer trainerRating,
      String trainerComment,
      boolean commentsHidden,
      LocalDateTime createdAt) {
  }
}
