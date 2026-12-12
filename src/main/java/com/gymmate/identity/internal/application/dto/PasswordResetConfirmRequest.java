package com.gymmate.identity.internal.application.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PasswordResetConfirmRequest(
        @NotBlank(message = "Token is required")
        @Size(max = 255, message = "Token is too long")
        String token,
        @NotBlank(message = "New password is required")
        @Size(max = 128, message = "Password must not exceed 128 characters")
        String newPassword
) {
}
