package com.gymmate.scheduling.internal.domain;

import java.time.LocalDateTime;
import java.util.UUID;

/** One member's stars and words about a gym or a trainer. */
public record ReviewComment(UUID id, UUID memberId, int rating, String comment, LocalDateTime createdAt) {
}
