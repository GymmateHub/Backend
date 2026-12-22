package com.gymmate.notification.internal.application.dto;

import com.gymmate.shared.validation.NoXss;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EmailSuppressionLookupRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Invalid email format")
        @Size(max = 255, message = "Email is too long")
        @NoXss(message = "Email contains invalid characters")
        String email) {
}
