package com.gymmate.scheduling.internal.application.dto;

import jakarta.validation.constraints.NotNull;

public record ReviewVisibilityRequest(@NotNull Boolean commentsHidden) {
}
