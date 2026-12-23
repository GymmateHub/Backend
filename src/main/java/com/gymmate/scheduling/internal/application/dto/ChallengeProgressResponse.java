package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.Challenge;
import com.gymmate.scheduling.internal.domain.ChallengeProgress;

import java.time.LocalDateTime;
import java.util.UUID;

public record ChallengeProgressResponse(
    UUID memberId,
    LocalDateTime joinedAt,
    long classesAttended,
    boolean completed
) {
  public static ChallengeProgressResponse from(Challenge challenge, ChallengeProgress p) {
    return new ChallengeProgressResponse(p.memberId(), p.joinedAt(), p.classesAttended(),
        challenge.isCompletedWith(p.classesAttended()));
  }
}
