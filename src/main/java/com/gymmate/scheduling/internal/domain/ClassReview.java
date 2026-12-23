package com.gymmate.scheduling.internal.domain;

import com.gymmate.shared.domain.GymScopedEntity;
import com.gymmate.shared.exception.DomainException;
import lombok.*;

import java.util.UUID;

/**
 * What a member thought of a class they attended: stars and an optional comment for the gym, and
 * for the trainer when the class had one. One per booking. The trainer stays the one who taught it,
 * whoever the session is given to later.
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Data
@EqualsAndHashCode(callSuper = true)
@Builder
public class ClassReview extends GymScopedEntity {

  public static final int MAX_COMMENT = 1000;

  private UUID bookingId;

  private UUID memberId;

  private UUID trainerId;

  private Integer gymRating;

  private String gymComment;

  private Integer trainerRating;

  private String trainerComment;

  // Set by the gym's owner. The stars still count, so hiding can't lift an average.
  private boolean commentsHidden;

  public void rate(int gymRating, String gymComment, Integer trainerRating, String trainerComment) {
    if (trainerId != null && trainerRating == null) {
      throw new DomainException("TRAINER_RATING_REQUIRED", "Rate the trainer too");
    }
    this.gymRating = stars(gymRating);
    this.gymComment = comment(gymComment);
    // Without a trainer there is nobody to rate.
    this.trainerRating = trainerId == null ? null : stars(trainerRating);
    this.trainerComment = trainerId == null ? null : comment(trainerComment);
  }

  private static int stars(int rating) {
    if (rating < 1 || rating > 5) {
      throw new DomainException("INVALID_RATING", "A rating is 1 to 5 stars");
    }
    return rating;
  }

  private static String comment(String text) {
    if (text == null || text.isBlank()) return null;
    String trimmed = text.strip();
    if (trimmed.length() > MAX_COMMENT) {
      throw new DomainException("COMMENT_TOO_LONG", "A comment can have at most " + MAX_COMMENT + " characters");
    }
    return trimmed;
  }
}
