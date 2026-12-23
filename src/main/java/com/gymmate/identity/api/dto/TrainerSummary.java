package com.gymmate.identity.api.dto;

import java.util.UUID;

/**
 * A trainer, exposed to other modules instead of the Trainer aggregate.
 *
 * @param active false when the trainer's profile or their account is not active
 */
public record TrainerSummary(UUID id, UUID userId, boolean active) {
}
