package com.gymmate.notification.internal.application.dto;

import com.gymmate.shared.validation.NoXss;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param reason why the address may receive email again; kept in the audit log */
public record EmailUnblockRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Invalid email format")
        @Size(max = 255, message = "Email is too long")
        @NoXss(message = "Email contains invalid characters")
        String email,

        @NotBlank(message = "Reason is required")
        @Size(min = 5, max = 500, message = "Reason must be between 5 and 500 characters")
        @NoXss(message = "Reason contains invalid characters")
        String reason) {
}
