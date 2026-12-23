package com.gymmate.scheduling.internal.domain;

import com.gymmate.shared.domain.GymScopedEntity;
import com.gymmate.shared.exception.DomainException;
import lombok.*;

import java.time.LocalDate;

/**
 * A fitness challenge a gym sets for its members: attend {@code targetClasses} of the gym's
 * classes between two dates, both included.
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Data
@EqualsAndHashCode(callSuper = true)
@Builder
public class Challenge extends GymScopedEntity {

  private String title;

  private String description;

  private String category;

  private Integer targetClasses;

  private LocalDate startDate;

  private LocalDate endDate;

  // What the gym awards for completing it
  @Builder.Default
  private Integer points = 0;

  public void updateDetails(String title, String description, String category, int targetClasses,
      LocalDate startDate, LocalDate endDate, int points) {
    if (endDate.isBefore(startDate)) {
      throw new DomainException("INVALID_CHALLENGE_DATES", "End date can't be before the start date");
    }
    this.title = title;
    this.description = description;
    this.category = category;
    this.targetClasses = targetClasses;
    this.startDate = startDate;
    this.endDate = endDate;
    this.points = points;
  }

  /**
   * @param earliestToday the earliest date it can be at the gym
   * @param latestToday the latest one; the same date when the gym's time zone is known
   */
  public ChallengeStatus statusOn(LocalDate earliestToday, LocalDate latestToday) {
    if (endDate.isBefore(earliestToday)) return ChallengeStatus.ENDED;
    return startDate.isAfter(latestToday) ? ChallengeStatus.UPCOMING : ChallengeStatus.ACTIVE;
  }

  public boolean isCompletedWith(long classesAttended) {
    return classesAttended >= targetClasses;
  }
}
