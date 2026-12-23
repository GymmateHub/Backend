package com.gymmate.billing.internal.application.dto;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;

import java.time.LocalDateTime;

/** @param expiresAt when the plan ends; one year from now if left out */
public record AdminChangePlanRequest(
        @NotBlank(message = "Tier name is required")
        String tierName,

        @Future(message = "Expiry date must be in the future")
        LocalDateTime expiresAt
) {
}
