package com.gymmate.identity.internal.application;

import com.gymmate.identity.internal.application.dto.LoginRequest;
import com.gymmate.identity.internal.application.dto.LoginResponse;
import com.gymmate.identity.internal.application.dto.PasswordResetConfirmRequest;
import com.gymmate.identity.internal.application.dto.PasswordResetRequest;
import com.gymmate.identity.internal.application.dto.RefreshTokenRequest;
import com.gymmate.identity.internal.application.dto.RegistrationResponse;
import com.gymmate.identity.internal.application.dto.ResendOtpRequest;
import com.gymmate.identity.internal.application.dto.TokenResponse;
import com.gymmate.identity.internal.application.dto.VerificationTokenResponse;
import com.gymmate.identity.internal.application.dto.VerifyOtpRequest;
import com.gymmate.notification.api.EmailApi;
import com.gymmate.shared.constants.AuditEventType;
import com.gymmate.shared.exception.BadRequestException;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.InvalidTokenException;
import com.gymmate.shared.exception.NotFoundException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import com.gymmate.shared.security.audit.AuditLog;
import com.gymmate.identity.internal.domain.PasswordResetToken;
import com.gymmate.identity.internal.domain.TokenBlacklist;
import com.gymmate.identity.internal.application.port.PasswordResetTokenRepository;
import com.gymmate.identity.internal.application.port.TokenBlacklistRepository;
import com.gymmate.identity.internal.application.dto.InviteAcceptRequest;
import com.gymmate.identity.api.spi.GymDirectory;
import com.gymmate.identity.internal.application.InviteService;
import com.gymmate.identity.internal.application.MemberService;
import com.gymmate.identity.internal.application.StaffService;
import com.gymmate.identity.internal.application.TrainerService;
import com.gymmate.identity.internal.application.UserService;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.constants.UserStatus;
import com.gymmate.identity.internal.application.dto.ValidateInviteResponse;
import com.gymmate.identity.internal.application.port.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Authentication Service handling user registration, login, logout, and token
 * management.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthenticationService {
    private final UserRepository userRepository;
    private final UserService userService;
    private final PasswordService passwordService;
    private final JwtService jwtService;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final EmailApi emailService;
    private final AuthenticationManager authenticationManager;
    private final TokenBlacklistRepository tokenBlacklistRepository;
    private final TotpService totpService;
    private final GymDirectory gymDirectory;
    private final InviteService inviteService;
    private final MemberService memberService;
    private final StaffService staffService;
    private final TrainerService trainerService;

    private final LoginAttemptService loginAttemptService;
    private final PasswordPolicyService passwordPolicyService;

    private static final int OTP_VALIDITY_MINUTES = 5;

    @Value("${app.password-reset.expiration-minutes:30}")
    private int passwordResetExpirationMinutes;

    @Value("${app.frontend-url:}")
    private String frontendUrl;

    /** How long the token from a temporary-password sign-in may be used to choose a new password. */
    @Value("${app.member-invite.change-token-minutes:15}")
    private int passwordChangeTokenMinutes;

    // ==================== AUTHENTICATION ====================

    @Transactional
    @AuditLog(eventType = AuditEventType.LOGIN_SUCCESS, message = "User login successful")
    public LoginResponse authenticate(LoginRequest request) {
        try {
            // Check if account is locked
            if (loginAttemptService.isAccountLocked(request.email())) {
                long remainingTime = loginAttemptService.getRemainingLockoutTime(request.email());
                throw new BadCredentialsException(
                        String.format("Account is locked. Try again in %d minutes", remainingTime));
            }

            log.debug("Attempting authentication for user: {}", request.email());

            User user = userRepository.findByEmail(request.email())
                    .orElseThrow(() -> {
                        loginAttemptService.loginFailed(request.email());
                        return new BadCredentialsException("User not found");
                    });

            log.debug("User found - ID: {}, email: {}", user.getId(), user.getEmail());

            // SECURITY: Spring Security's AuthenticationManager validates credentials -
            // ONLY ONCE
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.email(), request.password()));

            // Successful login - clear attempts
            loginAttemptService.loginSucceeded(request.email());

            if (user.getStatus() != UserStatus.ACTIVE && user.getStatus() != UserStatus.INACTIVE) {
                log.warn("User with invalid status attempted to login: {}", user.getEmail());
                throw new BadCredentialsException("Account is not accessible");
            }

            // If email is not verified, send OTP
            if (!user.isEmailVerified()) {
                log.debug("User login with unverified email: {} - Sending OTP", user.getEmail());
                requireReachableForOtp(user);

                String userId = user.getId().toString();
                String otp = totpService.generateOtp(userId);
                emailService.sendOtpEmail(user.getEmail(), user.getFirstName(), otp, 5, userId);

                log.info("OTP sent to unverified user during login: {}", user.getEmail());

                return new LoginResponse(
                        null,
                        null,
                        user.getId(),
                        user.getEmail(),
                        user.getFirstName(),
                        user.getLastName(),
                        user.getRole(),
                        user.getOrganisationId(),
                        null,
                        false);
            }

            // A temporary password from the gym (POST /api/members/{id}/invite) only lets the
            // member choose their own. No tokens until they do, so nothing else can be reached
            // with it; the sign-in isn't recorded as one either.
            if (user.isMustChangePassword()) {
                if (user.isTemporaryPasswordExpired(Instant.now())) {
                    throw new DomainException("TEMPORARY_PASSWORD_EXPIRED",
                            "Your temporary password has expired. Ask your gym to send new login details, "
                                    + "or use Forgot password? to set a password.");
                }
                String changeToken = issueResetToken(user, passwordChangeTokenMinutes);
                log.info("Temporary password used; password change required for user: {}", user.getId());
                return LoginResponse.passwordChangeRequired(user.getId(), user.getEmail(), user.getFirstName(),
                        user.getLastName(), user.getRole(), user.getOrganisationId(), changeToken);
            }

            UUID defaultGymId = resolveDefaultGymId(user);
            String accessToken = defaultGymId != null
                    ? jwtService.generateToken(user, defaultGymId)
                    : jwtService.generateToken(user);
            String refreshToken = jwtService.generateRefreshToken(user);

            userService.recordLogin(user.getId());

            log.info("User authenticated successfully: {}", user.getEmail());

            return new LoginResponse(
                    accessToken,
                    refreshToken,
                    user.getId(),
                    user.getEmail(),
                    user.getFirstName(),
                    user.getLastName(),
                    user.getRole(),
                    user.getOrganisationId(),
                    defaultGymId,
                    true);

        } catch (AuthenticationException ex) {
            loginAttemptService.loginFailed(request.email());
            log.error("Authentication failed for user: {}", request.email(), ex);
            throw new BadCredentialsException("Invalid email or password");
        }
    }

    @Transactional
    @AuditLog(eventType = AuditEventType.LOGOUT)
    public void logout(String token) {
        if (token == null || token.isEmpty() || token.trim().isBlank()) {
            log.debug("No token provided for logout");
            return;
        }

        try {
            UUID userId = jwtService.extractUserId(token);
            Date expiresAt = jwtService.extractExpiration(token);

            if (jwtService.isTokenBlacklisted(token)) {
                log.debug("Token is already blacklisted");
                return;
            }

            TokenBlacklist blacklistedToken = TokenBlacklist.create(token, userId, expiresAt, "User logout");
            tokenBlacklistRepository.save(blacklistedToken);

            log.info("Token blacklisted successfully for user: {}", userId);
        } catch (Exception e) {
            log.error("Failed to blacklist token: {}", e.getMessage(), e);
            throw new InvalidTokenException("Failed to logout: " + e.getMessage());
        }
    }

    // ==================== PASSWORD RESET ====================

    @Transactional
    @AuditLog(eventType = AuditEventType.PASSWORD_RESET_REQUEST, message = "Password reset requested")
    public void initiatePasswordReset(PasswordResetRequest request) {
        var userOpt = userRepository.findByEmail(request.email());
        if (userOpt.isEmpty()) {
            log.debug("Password reset requested for non-existent account");
            return;
        }
        User user = userOpt.get();

        String rawToken = issueResetToken(user, passwordResetExpirationMinutes);

        String resetLink = String.format("%s/reset-password?token=%s", frontendUrl, rawToken);
        emailService.sendPasswordResetEmail(user.getEmail(), user.getFirstName(), resetLink);
    }

    @Transactional
    public void confirmPasswordReset(PasswordResetConfirmRequest request) {
        String tokenHash = sha256Hex(request.token());
        PasswordResetToken resetToken = resetTokenRepository.findByToken(tokenHash)
                .or(() -> resetTokenRepository.findByToken(request.token()))
                .orElseThrow(() -> new InvalidTokenException("Invalid or expired password reset token"));

        if (resetToken.isExpired()) {
            resetTokenRepository.delete(resetToken);
            throw new InvalidTokenException("Password reset token has expired");
        }

        User user = resetToken.getUser();
        PasswordPolicyService.PasswordValidationResult policyResult =
                passwordPolicyService.validatePassword(request.newPassword(), user.getId());
        if (!policyResult.valid()) {
            throw new DomainException("WEAK_PASSWORD",
                    "Password does not meet security requirements: " + String.join(", ", policyResult.errors()));
        }

        String newHashedPassword = passwordService.encode(request.newPassword());
        user.setPasswordHash(newHashedPassword);
        user.markCredentialsChanged();
        user.clearTemporaryPassword();
        userRepository.save(user);

        passwordPolicyService.addToPasswordHistory(user.getId(), newHashedPassword);
        loginAttemptService.loginSucceeded(user.getEmail());
        resetTokenRepository.delete(resetToken);
    }

    // ==================== TOKEN MANAGEMENT ====================

    @Transactional
    public TokenResponse refreshToken(RefreshTokenRequest request) {
        String rawRefreshToken = request.refreshToken();
        if (!jwtService.validateRefreshToken(rawRefreshToken)) {
            throw new InvalidTokenException("Invalid refresh token");
        }

        UUID userId = jwtService.extractUserId(rawRefreshToken);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId.toString()));

        if (!user.isActive()) {
            throw new InvalidTokenException("Account is not active");
        }

        if (user.isTokenIssuedBeforeCredentialChange(jwtService.extractIssuedAt(rawRefreshToken))) {
            throw new InvalidTokenException("Refresh token has been revoked due to credential change");
        }

        UUID gymId;
        if (request.tenantId() != null) {
            gymId = validateRequestedGymForUser(user, request.tenantId());
        } else {
            gymId = resolveDefaultGymId(user);
        }

        // Rotate refresh token: blacklist the consumed refresh token so it cannot be replayed.
        Date expiresAt = jwtService.extractExpiration(rawRefreshToken);
        if (expiresAt != null && !jwtService.isTokenBlacklisted(rawRefreshToken)) {
            tokenBlacklistRepository.save(
                    TokenBlacklist.create(rawRefreshToken, userId, expiresAt, "Refresh token rotated"));
        }

        String newAccessToken = gymId != null
                ? jwtService.generateToken(user, gymId)
                : jwtService.generateToken(user);
        String newRefreshToken = jwtService.generateRefreshToken(user);

        return new TokenResponse(newAccessToken, newRefreshToken);
    }

    // ==================== USER REGISTRATION ====================

    @Transactional
    public LoginResponse acceptInvite(InviteAcceptRequest request) {
        log.info("Processing team invite acceptance");

        ValidateInviteResponse validated = inviteService.validateInvite(request.inviteToken());

        if (validated.expired()) {
            throw new InvalidTokenException("Invite has expired");
        }

        validatePassword(request.password());

        if (userRepository.existsByEmail(validated.email())) {
            throw new DomainException("USER_ALREADY_EXISTS", "User with this email already exists");
        }

        // Mark invite as accepted
        inviteService.acceptInvite(request.inviteToken());

        // Create User
        User user = User.builder()
                .email(validated.email())
                .firstName(request.firstName() != null ? request.firstName() : validated.firstName())
                .lastName(request.lastName() != null ? request.lastName() : validated.lastName())
                .phone(request.phone())
                .passwordHash(passwordService.encode(request.password()))
                .role(validated.role())
                .status(UserStatus.ACTIVE)
                .emailVerified(true)
                .build();
        user.setOrganisationId(validated.organisationId());

        user = userRepository.save(user);

        // BUG-003: acceptInvite() previously only created the User row, leaving no
        // Member/Staff/Trainer domain entity — every subsequent /api/members/me,
        // /api/staff, /api/trainers call for this user then 404'd. Create the matching
        // profile now, with sensible defaults for fields the invite flow doesn't
        // collect.
        switch (user.getRole()) {
            case MEMBER -> memberService.createMember(user.getId(), validated.gymId(), null);
            case STAFF -> staffService.createStaff(user.getId(), "Staff", "General",
                    null, java.time.LocalDate.now(), "full_time");
            case TRAINER -> trainerService.createTrainer(user.getId(), new String[0], null,
                    null, null, java.time.LocalDate.now(), "full_time", validated.gymId());
            default -> {
                // ADMIN and other org-level roles have no separate domain profile.
            }
        }

        String accessToken = validated.gymId() != null
                ? jwtService.generateToken(user, validated.gymId())
                : jwtService.generateToken(user);
        String refreshToken = jwtService.generateRefreshToken(user);

        return new LoginResponse(
                accessToken,
                refreshToken,
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.getRole(),
                user.getOrganisationId(),
                validated.gymId(),
                true);
    }

    // ==================== OTP VERIFICATION ====================

    /** Codes to a suppressed address are never sent, so say so instead of leaving the user waiting. */
    private void requireReachableForOtp(User user) {
        if (emailService.isUndeliverable(user.getEmail())) {
            throw new DomainException("EMAIL_UNDELIVERABLE",
                    "We can't deliver email to this address, so we can't send your code. Please contact support.");
        }
    }

    public RegistrationResponse sendOtpForUser(User user) {
        log.debug("Sending OTP for user: {}", user.getEmail());

        if (user.isEmailVerified()) {
            throw new BadRequestException("Email already verified.");
        }

        String userId = user.getId().toString();
        String otp = totpService.generateOtp(userId);

        emailService.sendOtpEmail(user.getEmail(), user.getFirstName(), otp, OTP_VALIDITY_MINUTES, userId);
        log.info("OTP email sent to user: {}", user.getEmail());

        return new RegistrationResponse(
                userId,
                "An OTP has been sent to your email for verification.",
                OTP_VALIDITY_MINUTES * 60,
                null);
    }

    @Transactional
    public RegistrationResponse resendOtp(ResendOtpRequest request) {
        User user = userRepository.findById(UUID.fromString(request.userId()))
                .orElseThrow(() -> new NotFoundException("User not found"));

        if (user.isEmailVerified()) {
            throw new BadRequestException("Email already verified.");
        }

        requireReachableForOtp(user);

        if (!totpService.checkAndUpdateRateLimit(request.userId())) {
            long remainingSeconds = totpService.getRemainingRateLimitSeconds(request.userId());
            throw new BadRequestException(
                    String.format("Please wait %d seconds before requesting another OTP", remainingSeconds));
        }

        String otp = totpService.generateOtp(request.userId());
        emailService.sendOtpEmail(user.getEmail(), user.getFirstName(), otp, OTP_VALIDITY_MINUTES, request.userId());

        log.info("OTP resent to user: {}", user.getEmail());

        return new RegistrationResponse(
                request.userId(),
                "OTP resent to your email",
                OTP_VALIDITY_MINUTES * 60,
                60L);
    }

    @Transactional
    public VerificationTokenResponse verifyOtp(VerifyOtpRequest request) {
        User user = userRepository.findById(UUID.fromString(request.userId()))
                .orElseThrow(() -> new NotFoundException("User not found"));

        if (user.isEmailVerified()) {
            throw new BadRequestException("Email already verified.");
        }

        if (!totpService.verifyOtp(request.userId(), request.otp())) {
            int remainingAttempts = totpService.getRemainingAttempts(request.userId());
            if (remainingAttempts <= 0) {
                throw new BadRequestException("Maximum OTP attempts exceeded. Please request a new OTP.");
            }
            throw new BadRequestException(String.format("Invalid OTP. %d attempts remaining.", remainingAttempts));
        }

        user.setEmailVerified(true);
        user.setStatus(UserStatus.ACTIVE);
        userRepository.save(user);

        emailService.sendWelcomeEmail(user.getEmail(), user.getFirstName());

        log.info("Email verified and user activated for userId: {}", user.getId());

        // BUG-002: issue tokens on verify so the user is immediately logged in, same as
        // acceptInvite().
        UUID defaultGymId = resolveDefaultGymId(user);
        String accessToken = defaultGymId != null
                ? jwtService.generateToken(user, defaultGymId)
                : jwtService.generateToken(user);
        String refreshToken = jwtService.generateRefreshToken(user);

        return new VerificationTokenResponse(
                null,
                "Email verified successfully. Your account is now active.",
                0,
                accessToken,
                refreshToken,
                user.getId(),
                user.getEmail(),
                user.getRole(),
                user.getOrganisationId(),
                defaultGymId);
    }

    // Update password change methods to check history
    @Transactional
    @AuditLog(eventType = AuditEventType.PASSWORD_CHANGE, message = "Password changed successfully")
    public void changePassword(UUID userId, String oldPassword, String newPassword) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId.toString()));

        // Verify old password
        if (!passwordService.matches(oldPassword, user.getPasswordHash())) {
            // DomainException (400), not BadCredentialsException (401): a wrong current password
            // must not look like an expired session to the client.
            throw new DomainException("INVALID_CURRENT_PASSWORD", "Current password is incorrect");
        }

        // Validate new password
        PasswordPolicyService.PasswordValidationResult result = passwordPolicyService.validatePassword(newPassword,
                userId);

        if (!result.valid()) {
            throw new DomainException("WEAK_PASSWORD",
                    "Password does not meet security requirements: " + String.join(", ", result.errors()));
        }

        // Update password and revoke tokens issued prior to change
        String newHashedPassword = passwordService.encode(newPassword);
        user.setPasswordHash(newHashedPassword);
        user.markCredentialsChanged();
        user.clearTemporaryPassword();
        userRepository.save(user);

        // Add to password history
        passwordPolicyService.addToPasswordHistory(userId, newHashedPassword);
    }

    // ==================== PRIVATE HELPERS ====================

    private UUID validateRequestedGymForUser(User user, UUID requestedGymId) {
        if (user.getRole() == UserRole.SUPER_ADMIN) {
            return requestedGymId;
        }
        if (user.getOrganisationId() == null) {
            throw new InvalidTokenException("User is not associated with an organisation");
        }
        try {
            GymDirectory.GymSummary gym = gymDirectory.getGymSummary(requestedGymId);
            if (!user.getOrganisationId().equals(gym.organisationId())) {
                log.warn("Cross-tenant gym {} requested on refresh for user {}", requestedGymId, user.getId());
                throw new InvalidTokenException("Invalid gym context for user");
            }
            return requestedGymId;
        } catch (ResourceNotFoundException e) {
            throw new InvalidTokenException("Invalid gym context for user");
        }
    }

    /**
     * Replaces any outstanding reset token of the user with a new one and returns the raw token
     * (only its SHA-256 is stored). Used for reset links and for temporary-password sign-ins.
     */
    private String issueResetToken(User user, int expirationMinutes) {
        resetTokenRepository.deleteByUser_Id(user.getId());
        String rawToken = UUID.randomUUID().toString();
        resetTokenRepository.save(PasswordResetToken.create(user, sha256Hex(rawToken), expirationMinutes));
        return rawToken;
    }

    private static String sha256Hex(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Enforces the password policy for a new account; package-visible for the identity facade. */
    void validatePassword(String password) {
        PasswordPolicyService.PasswordValidationResult result = passwordPolicyService.validatePassword(password, null);

        if (!result.valid()) {
            throw new DomainException("WEAK_PASSWORD",
                    "Password does not meet security requirements: " + String.join(", ", result.errors()));
        }
    }

    private UUID resolveDefaultGymId(User user) {
        if (user == null || user.getOrganisationId() == null) {
            return null;
        }
        try {
            UUID homeGymId = user.getRole() == UserRole.TRAINER
                    ? trainerService.findHomeGymId(user.getId()).orElse(null)
                    : null;
            return gymDirectory.findDefaultActiveGymId(user.getOrganisationId(), homeGymId).orElse(null);
        } catch (Exception e) {
            log.debug("Could not resolve active gym for user {}: {}", user.getEmail(), e.getMessage());
        }
        return null;
    }

}
