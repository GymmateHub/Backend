package com.gymmate.identity.internal.domain;

import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.constants.UserStatus;
import com.gymmate.shared.domain.TenantEntity;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

/**
 * User entity with tenant isolation via Hibernate @Filter.
 * Extends TenantJpaEntity which provides:
 * - organisationId field with automatic TenantContext population on persist
 * - @FilterDef/@Filter for automatic tenant-scoped queries
 *
 * NOTE: JwtAuthenticationFilter calls findById() BEFORE tenant context is set,
 * which is safe because TenantFilterAspect only enables the filter when
 * TenantContext.getCurrentTenantId() is non-null.
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Data
@EqualsAndHashCode(callSuper = true)
@Builder
public class User extends TenantEntity {

  private String email;

  private String passwordHash;

  @Builder.Default
  private boolean emailVerified = false;

  private String emailVerificationToken;

  private String passwordResetToken;

  private LocalDateTime passwordResetExpires;

  // Profile
  private String firstName;

  private String lastName;

  private String phone;

  private LocalDate dateOfBirth;

  private String gender; // male, female, other, prefer_not_to_say

  private String profilePhotoUrl;

  // Role & Status

  @Builder.Default
  private UserRole role = UserRole.MEMBER;

  @Builder.Default
  private UserStatus status = UserStatus.ACTIVE;

  // Preferences

  @Builder.Default
  private String preferences = "{}";

  // Security
  @Builder.Default
  private boolean twoFactorEnabled = false;

  private String twoFactorSecret;

  private LocalDateTime lastLoginAt;

  @Builder.Default
  private Integer loginAttempts = 0;

  private LocalDateTime lockedUntil;

  private Instant credentialsChangedAt;

  /**
   * The password was set by the gym (a temporary password emailed by staff) and must be replaced
   * by the member before they get tokens. See {@link #issueTemporaryPassword}.
   */
  @Builder.Default
  private boolean mustChangePassword = false;

  /** When the temporary password stops working; null when there is none. */
  private Instant temporaryPasswordExpiresAt;

  public void markCredentialsChanged() {
    this.credentialsChangedAt = Instant.now();
  }

  /**
   * Replaces the password with a temporary one that only lets the user choose a new password.
   * Tokens issued before it stop working.
   */
  public void issueTemporaryPassword(String passwordHash, Instant expiresAt) {
    this.passwordHash = passwordHash;
    this.mustChangePassword = true;
    this.temporaryPasswordExpiresAt = expiresAt;
    markCredentialsChanged();
  }

  /** The user chose their own password (first sign-in, reset or change). */
  public void clearTemporaryPassword() {
    this.mustChangePassword = false;
    this.temporaryPasswordExpiresAt = null;
  }

  public boolean isTemporaryPasswordExpired(Instant now) {
    return mustChangePassword && temporaryPasswordExpiresAt != null && !now.isBefore(temporaryPasswordExpiresAt);
  }

  public boolean isTokenIssuedBeforeCredentialChange(Date issuedAt) {
    if (credentialsChangedAt == null || issuedAt == null) {
      return false;
    }
    // Tokens carry whole seconds: without this, signing in during the second of the change is refused.
    return issuedAt.toInstant().isBefore(credentialsChangedAt.truncatedTo(ChronoUnit.SECONDS));
  }

  public void updateLastLogin() {
    this.lastLoginAt = LocalDateTime.now();
    this.loginAttempts = 0;
  }

  public boolean isActive() {
    return status == UserStatus.ACTIVE && (lockedUntil == null || lockedUntil.isBefore(LocalDateTime.now()));
  }

  public String getFullName() {
    if (firstName != null && lastName != null) {
      return firstName + " " + lastName;
    }
    return email;
  }

  public void updateProfile(String firstName, String lastName, String phone) {
    if (firstName != null) this.firstName = firstName;
    if (lastName != null) this.lastName = lastName;
    if (phone != null) this.phone = phone;
  }

  public void deactivate() {
    this.status = UserStatus.INACTIVE;
  }

  public void activate() {
    this.status = UserStatus.ACTIVE;
  }

  public void suspend() {
    this.status = UserStatus.SUSPENDED;
  }

  public void ban() {
    this.status = UserStatus.BANNED;
  }

  public void incrementLoginAttempts() {
    this.loginAttempts++;
    if (this.loginAttempts >= 5) {
      this.lockedUntil = LocalDateTime.now().plusHours(1);
    }
  }

  public void resetLoginAttempts() {
    this.loginAttempts = 0;
    this.lockedUntil = null;
  }

  public void verifyEmail() {
    this.emailVerified = true;
    this.emailVerificationToken = null;
  }
}
