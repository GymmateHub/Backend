package com.gymmate.identity.internal.application.dto;

import java.time.Instant;

/**
 * Login details were emailed: where they went and when the temporary password stops working.
 * Never carries the password itself.
 */
public record MemberInviteResponse(String email, Instant expiresAt) {
}
