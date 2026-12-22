package com.gymmate.identity.internal.application.dto;

import com.gymmate.shared.constants.UserRole;

import com.gymmate.shared.security.RolePermissions;

import java.util.List;
import java.util.UUID;

public record LoginResponse(
        String accessToken,
        String refreshToken,
        UUID userId,
        String email,
        String firstName,
        String lastName,
        UserRole role,
        UUID organisationId,
        UUID gymId,
        boolean emailVerified,
        // Granted by the role (shared.security.RolePermissions); the frontend shows screens from it.
        List<String> permissions,
        // True when the password used was a temporary one from the gym. No tokens are issued then:
        // the client sends passwordChangeToken and the new password to /auth/password-reset/confirm,
        // then signs in again with the new password.
        boolean passwordChangeRequired,
        String passwordChangeToken
) {

    public LoginResponse(String accessToken, String refreshToken, UUID userId, String email, String firstName,
                         String lastName, UserRole role, UUID organisationId, UUID gymId, boolean emailVerified) {
        this(accessToken, refreshToken, userId, email, firstName, lastName, role, organisationId, gymId, emailVerified,
                RolePermissions.authorities(role == null ? null : role.name()), false, null);
    }

    /** A sign-in with a temporary password: no tokens, only the one-use token to choose a new one. */
    public static LoginResponse passwordChangeRequired(UUID userId, String email, String firstName, String lastName,
                                                       UserRole role, UUID organisationId, String changeToken) {
        return new LoginResponse(null, null, userId, email, firstName, lastName, role, organisationId, null, true,
                RolePermissions.authorities(role == null ? null : role.name()), true, changeToken);
    }
}
