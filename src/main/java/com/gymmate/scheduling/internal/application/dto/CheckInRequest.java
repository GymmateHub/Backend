package com.gymmate.scheduling.internal.application.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** A member's scan of the code on a session's check-in screen. */
public record CheckInRequest(
    @NotNull UUID scheduleId,
    @NotBlank @Size(max = 64) String code
) {
}
