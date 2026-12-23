package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.Challenge;
import com.gymmate.scheduling.internal.domain.ChallengeProgress;
import com.gymmate.scheduling.internal.domain.ChallengeStatus;

import java.time.LocalDate;
import java.util.UUID;

/** @param myProgress the calling member's own progress; null when they haven't joined, and for staff */
public record ChallengeResponse(
    UUID id,
    UUID gymId,
    String title,
    String description,
    String category,
    Integer targetClasses,
    LocalDate startDate,
    LocalDate endDate,
    Integer points,
    ChallengeStatus status,
    long participantCount,
    ChallengeProgressResponse myProgress
) {
  public static ChallengeResponse from(Challenge c, ChallengeStatus status, long participantCount, ChallengeProgress mine) {
    return new ChallengeResponse(c.getId(), c.getGymId(), c.getTitle(), c.getDescription(), c.getCategory(),
        c.getTargetClasses(), c.getStartDate(), c.getEndDate(), c.getPoints(), status, participantCount,
        mine == null ? null : ChallengeProgressResponse.from(c, mine));
  }
}
