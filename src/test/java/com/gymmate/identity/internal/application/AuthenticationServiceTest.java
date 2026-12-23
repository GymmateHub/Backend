package com.gymmate.identity.internal.application;

import com.gymmate.notification.api.EmailApi;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.identity.internal.application.InviteService;
import com.gymmate.identity.internal.application.MemberService;
import com.gymmate.identity.internal.application.StaffService;
import com.gymmate.identity.internal.application.TrainerService;
import com.gymmate.identity.internal.application.UserService;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.identity.internal.application.port.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthenticationServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private UserService userService;
    @Mock
    private PasswordService passwordService;
    @Mock
    private JwtService jwtService; // Needed for completeness of mock injection
    @Mock
    private EmailApi emailService;
    @Mock
    private com.gymmate.identity.api.spi.GymDirectory gymDirectory;
    @Mock
    private InviteService inviteService;
    @Mock
    private TotpService totpService;
    @Mock
    private MemberService memberService;
    @Mock
    private StaffService staffService;
    @Mock
    private TrainerService trainerService;

    // We need all dependencies for @InjectMocks to work if constructor injection is
    // used (which it is)
    // However, Mockito is smart enough to inject mocks by type.
    // If some are missing (like repositories), it might fail if they are required
    // in the constructor and not mocked.
    // Let's add the rest just in case or rely on lenient mocks if not used.
    @Mock
    private com.gymmate.identity.internal.application.port.PasswordResetTokenRepository resetTokenRepository;
    @Mock
    private org.springframework.security.authentication.AuthenticationManager authenticationManager;
    @Mock
    private com.gymmate.identity.internal.application.port.TokenBlacklistRepository tokenBlacklistRepository;
    @Mock
    private LoginAttemptService loginAttemptService;
    @Mock
    private PasswordPolicyService passwordPolicyService;

    @InjectMocks
    private AuthenticationService authenticationService;

    // ---- authenticated change password ----

    private User userWithPassword(UUID id) {
        User user = User.builder().email("owner@example.com").passwordHash("old-hash").build();
        user.setId(id);
        return user;
    }

    @Test
    void changePassword_updatesHashAndHistory() {
        UUID id = UUID.randomUUID();
        User user = userWithPassword(id);
        when(userRepository.findById(id)).thenReturn(java.util.Optional.of(user));
        when(passwordService.matches("OldPassword123!", "old-hash")).thenReturn(true);
        when(passwordPolicyService.validatePassword("NewPassword123!", id))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(true, List.of()));
        when(passwordService.encode("NewPassword123!")).thenReturn("new-hash");

        authenticationService.changePassword(id, "OldPassword123!", "NewPassword123!");

        assertEquals("new-hash", user.getPasswordHash());
        verify(userRepository).save(user);
        verify(passwordPolicyService).addToPasswordHistory(id, "new-hash");
    }

    @Test
    void changePassword_wrongCurrentPasswordIsBadRequestNotUnauthorized() {
        UUID id = UUID.randomUUID();
        User user = userWithPassword(id);
        when(userRepository.findById(id)).thenReturn(java.util.Optional.of(user));
        when(passwordService.matches("wrong", "old-hash")).thenReturn(false);

        DomainException ex = assertThrows(DomainException.class,
                () -> authenticationService.changePassword(id, "wrong", "NewPassword123!"));

        assertEquals("INVALID_CURRENT_PASSWORD", ex.getErrorCode());
        assertEquals("old-hash", user.getPasswordHash());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void changePassword_rejectsPasswordThatFailsPolicy() {
        UUID id = UUID.randomUUID();
        User user = userWithPassword(id);
        when(userRepository.findById(id)).thenReturn(java.util.Optional.of(user));
        when(passwordService.matches("OldPassword123!", "old-hash")).thenReturn(true);
        when(passwordPolicyService.validatePassword("short", id))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(false, List.of("too short")));

        DomainException ex = assertThrows(DomainException.class,
                () -> authenticationService.changePassword(id, "OldPassword123!", "short"));

        assertEquals("WEAK_PASSWORD", ex.getErrorCode());
        assertEquals("old-hash", user.getPasswordHash());
        verify(userRepository, never()).save(any(User.class));
        verify(passwordPolicyService, never()).addToPasswordHistory(any(), anyString());
    }

    // ---- refresh keeps the gym context (GMH-007/014) ----

    @Test
    void refreshWithoutTenantIdIssuesTokenForDefaultGym() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID gymId = UUID.randomUUID();
        User user = userWithPassword(userId);
        user.setOrganisationId(orgId);
        when(jwtService.validateRefreshToken("refresh")).thenReturn(true);
        when(jwtService.extractUserId("refresh")).thenReturn(userId);
        when(jwtService.extractIssuedAt("refresh")).thenReturn(new java.util.Date());
        when(jwtService.extractExpiration("refresh")).thenReturn(new java.util.Date(System.currentTimeMillis() + 60_000));
        when(userRepository.findById(userId)).thenReturn(java.util.Optional.of(user));
        when(gymDirectory.findDefaultActiveGymId(orgId, null)).thenReturn(java.util.Optional.of(gymId));
        when(jwtService.generateToken(user, gymId)).thenReturn("access-with-gym");

        var tokens = authenticationService.refreshToken(
                new com.gymmate.identity.internal.application.dto.RefreshTokenRequest("refresh", null));

        org.assertj.core.api.Assertions.assertThat(tokens.accessToken()).isEqualTo("access-with-gym");
        verify(tokenBlacklistRepository).save(any());
    }

    @Test
    void refreshWithForeignGymIdIsRejected() {
        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID otherOrgId = UUID.randomUUID();
        UUID foreignGymId = UUID.randomUUID();
        User user = userWithPassword(userId);
        user.setOrganisationId(orgId);
        when(jwtService.validateRefreshToken("refresh")).thenReturn(true);
        when(jwtService.extractUserId("refresh")).thenReturn(userId);
        when(jwtService.extractIssuedAt("refresh")).thenReturn(new java.util.Date());
        when(userRepository.findById(userId)).thenReturn(java.util.Optional.of(user));
        when(gymDirectory.getGymSummary(foreignGymId))
                .thenReturn(new com.gymmate.identity.api.spi.GymDirectory.GymSummary(foreignGymId, "Other", otherOrgId));

        assertThrows(com.gymmate.shared.exception.InvalidTokenException.class,
                () -> authenticationService.refreshToken(
                        new com.gymmate.identity.internal.application.dto.RefreshTokenRequest("refresh", foreignGymId)));
        verify(tokenBlacklistRepository, never()).save(any());
    }

    @Test
    void initiatePasswordReset_doesNotThrowForUnknownEmail() {
        when(userRepository.findByEmail("missing@example.com")).thenReturn(java.util.Optional.empty());

        assertDoesNotThrow(() -> authenticationService.initiatePasswordReset(
                new com.gymmate.identity.internal.application.dto.PasswordResetRequest("missing@example.com")));
        verifyNoInteractions(emailService);
    }

    @Test
    void confirmPasswordReset_enforcesPasswordPolicy() {
        UUID userId = UUID.randomUUID();
        User user = userWithPassword(userId);
        var resetToken = com.gymmate.identity.internal.domain.PasswordResetToken.create(user, "hashed", 30);
        when(resetTokenRepository.findByToken(anyString())).thenReturn(java.util.Optional.of(resetToken));
        when(passwordPolicyService.validatePassword("weak", userId))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(false, List.of("too short")));

        DomainException ex = assertThrows(DomainException.class,
                () -> authenticationService.confirmPasswordReset(
                        new com.gymmate.identity.internal.application.dto.PasswordResetConfirmRequest("raw-token", "weak")));

        assertEquals("WEAK_PASSWORD", ex.getErrorCode());
        verify(userRepository, never()).save(any(User.class));
    }

    // ---- temporary passwords from the gym ----

    private User memberWithTemporaryPassword(java.time.Instant expiresAt) {
        User user = User.builder().email("ada@example.com").firstName("Ada").lastName("Lovelace")
                .role(com.gymmate.shared.constants.UserRole.MEMBER)
                .status(com.gymmate.shared.constants.UserStatus.ACTIVE)
                .emailVerified(true).passwordHash("temp-hash").build();
        user.setId(UUID.randomUUID());
        user.issueTemporaryPassword("temp-hash", expiresAt);
        return user;
    }

    @Test
    void authenticate_withTemporaryPassword_returnsAChangeTokenAndNoSession() {
        org.springframework.test.util.ReflectionTestUtils.setField(authenticationService, "passwordChangeTokenMinutes", 15);
        User user = memberWithTemporaryPassword(java.time.Instant.now().plusSeconds(3600));
        when(userRepository.findByEmail("ada@example.com")).thenReturn(java.util.Optional.of(user));

        var response = authenticationService.authenticate(
                new com.gymmate.identity.internal.application.dto.LoginRequest("ada@example.com", "k7mpq-x4r9t-czw2h"));

        assertTrue(response.passwordChangeRequired());
        assertNull(response.accessToken());
        assertNull(response.refreshToken());
        assertNull(response.gymId());
        assertNotNull(response.passwordChangeToken());
        var saved = org.mockito.ArgumentCaptor.forClass(com.gymmate.identity.internal.domain.PasswordResetToken.class);
        verify(resetTokenRepository).deleteByUser_Id(user.getId());
        verify(resetTokenRepository).save(saved.capture());
        // Only the hash is stored, and it is short-lived.
        assertNotEquals(response.passwordChangeToken(), saved.getValue().getToken());
        assertEquals(64, saved.getValue().getToken().length());
        assertTrue(saved.getValue().getExpiryDate().isBefore(java.time.LocalDateTime.now().plusMinutes(16)));
        verify(jwtService, never()).generateToken(any(User.class));
        verify(jwtService, never()).generateToken(any(User.class), any());
        verify(jwtService, never()).generateRefreshToken(any(User.class));
        verify(userService, never()).recordLogin(any());
    }

    @Test
    void authenticate_withExpiredTemporaryPassword_isRefusedWithAClearMessage() {
        User user = memberWithTemporaryPassword(java.time.Instant.now().minusSeconds(60));
        when(userRepository.findByEmail("ada@example.com")).thenReturn(java.util.Optional.of(user));

        DomainException ex = assertThrows(DomainException.class, () -> authenticationService.authenticate(
                new com.gymmate.identity.internal.application.dto.LoginRequest("ada@example.com", "k7mpq-x4r9t-czw2h")));

        assertEquals("TEMPORARY_PASSWORD_EXPIRED", ex.getErrorCode());
        verify(resetTokenRepository, never()).save(any());
        verify(jwtService, never()).generateRefreshToken(any(User.class));
    }

    @Test
    void confirmPasswordReset_endsTheTemporaryPassword() {
        User user = memberWithTemporaryPassword(java.time.Instant.now().plusSeconds(3600));
        var resetToken = com.gymmate.identity.internal.domain.PasswordResetToken.create(user, "hashed", 15);
        when(resetTokenRepository.findByToken(anyString())).thenReturn(java.util.Optional.of(resetToken));
        when(passwordPolicyService.validatePassword("Kettle!Bell#2026swing", user.getId()))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(true, List.of()));
        when(passwordService.encode("Kettle!Bell#2026swing")).thenReturn("own-hash");

        authenticationService.confirmPasswordReset(
                new com.gymmate.identity.internal.application.dto.PasswordResetConfirmRequest("raw", "Kettle!Bell#2026swing"));

        assertFalse(user.isMustChangePassword());
        assertNull(user.getTemporaryPasswordExpiresAt());
        assertEquals("own-hash", user.getPasswordHash());
        verify(userRepository).save(user);
    }

    @Test
    void changePassword_endsTheTemporaryPassword() {
        User user = memberWithTemporaryPassword(java.time.Instant.now().plusSeconds(3600));
        when(userRepository.findById(user.getId())).thenReturn(java.util.Optional.of(user));
        when(passwordService.matches("k7mpq-x4r9t-czw2h", "temp-hash")).thenReturn(true);
        when(passwordPolicyService.validatePassword("Kettle!Bell#2026swing", user.getId()))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(true, List.of()));
        when(passwordService.encode("Kettle!Bell#2026swing")).thenReturn("own-hash");

        authenticationService.changePassword(user.getId(), "k7mpq-x4r9t-czw2h", "Kettle!Bell#2026swing");

        assertFalse(user.isMustChangePassword());
    }
}
