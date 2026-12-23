package com.gymmate.scheduling.internal.domain;

import java.time.LocalDateTime;
import java.util.UUID;

/** A member taking part in a challenge, and the classes they have attended within its dates. */
public record ChallengeProgress(UUID challengeId, UUID memberId, LocalDateTime joinedAt, long classesAttended) {
}
