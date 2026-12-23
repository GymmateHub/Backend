package com.gymmate.onboarding.internal.application.dto;

import com.gymmate.shared.validation.NoXss;
import com.gymmate.shared.validation.SafeHtml;
import com.gymmate.shared.constants.UserRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record OwnerRegistrationRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Email must be valid")
        @Size(max = 255, message = "Email must not exceed 255 characters")
        @SafeHtml(message = "Email contains unsafe HTML content")
        @NoXss
        String email,

        @NotBlank(message = "First name is required")
        @Size(min = 2, max = 100, message = "First name must be between 2 and 100 characters")
        @SafeHtml
        @NoXss
        String firstName,

        @NotBlank(message = "Last name is required")
        @Size(min = 2, max = 100, message = "Last name must be between 2 and 100 characters")
        @SafeHtml
        @NoXss
        String lastName,

        @NotBlank(message = "Password is required")
        @Size(min = 12, max = 100, message = "Password must be at least 12 characters long")
        @NoXss
        String password,

        @Pattern(regexp = "^[+]?[0-9]{10,20}$", message = "Phone number must be valid")
        @SafeHtml
        @Size(max = 20, message = "Phone number must not exceed 20 characters")
        String phone,

        @SafeHtml
        @Size(min = 2, max = 100, message = "Organisation name must be between 2 and 100 characters")
        String organisationName,

        @SafeHtml
        @Size(min = 2, max = 100, message = "Gym name must be between 2 and 100 characters")
        String gymName,

        @SafeHtml
        String timezone,

        @SafeHtml
        String country) {

    /**
     * Forms send fields as typed: a phone keyboard adds a space after an autocompleted word, and an
     * optional field left empty arrives as "". So the ends are trimmed (not the password's), and an
     * empty optional field counts as not given, which the service fills with its default.
     */
    public OwnerRegistrationRequest {
        email = trim(email);
        firstName = trim(firstName);
        lastName = trim(lastName);
        phone = emptyToNull(phone);
        organisationName = emptyToNull(organisationName);
        gymName = emptyToNull(gymName);
        timezone = emptyToNull(timezone);
        country = emptyToNull(country);
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    private static String emptyToNull(String value) {
        String trimmed = trim(value);
        return trimmed == null || trimmed.isEmpty() ? null : trimmed;
    }

    public UserRole role() {
        return UserRole.GYM_OWNER;
    }
}
