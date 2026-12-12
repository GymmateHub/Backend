package com.gymmate.identity.internal.application;

import com.gymmate.configuration.api.MessageTemplateConfigApi;
import com.gymmate.configuration.api.dto.RenderedEmail;
import com.gymmate.notification.api.EmailApi;
import com.gymmate.shared.exception.BadRequestException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import com.gymmate.identity.internal.application.dto.InviteRequest;
import com.gymmate.identity.internal.application.dto.InviteResponse;
import com.gymmate.identity.internal.application.dto.ValidateInviteResponse;
import com.gymmate.shared.constants.InviteStatus;
import com.gymmate.identity.api.spi.GymDirectory;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.identity.internal.domain.UserInvite;
import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.RolePermissions;
import com.gymmate.identity.internal.application.port.UserInviteRepository;
import com.gymmate.identity.internal.application.port.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

@Slf4j
@Service
@RequiredArgsConstructor
public class InviteService {

    private final UserInviteRepository userInviteRepository;
    private final UserRepository userRepository;
    private final GymDirectory gymDirectory;
    private final EmailApi emailService;
    private final MessageTemplateConfigApi messageTemplateConfigApi;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Transactional
    public InviteResponse createInvite(UUID gymId, InviteRequest request, UUID invitedByUserId) {
        GymDirectory.GymSummary gym = gymDirectory.getGymSummary(gymId);
        User inviter = userRepository.findById(invitedByUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User", invitedByUserId.toString()));
        verifyGymAccess(gym);

        // Check if user already exists
        if (userRepository.existsByEmail(request.email())) {
            throw new BadRequestException("User with this email already exists");
        }

        // Check if pending invite exists
        List<UserInvite> existing = userInviteRepository.findByEmailAndGymId(request.email(), gymId);
        for (UserInvite invite : existing) {
            if (invite.getStatus() == InviteStatus.PENDING && !invite.isExpired()) {
                throw new BadRequestException("A pending invite already exists for this email");
            }
        }

        // A Gym Owner builds the team: managers, staff and trainers. Members join through
        // Add Member or the app; owners and platform admins are never invited.
        if (!RolePermissions.INVITABLE_ROLES.contains(request.role())) {
            throw new BadRequestException("Only managers, staff and trainers can be invited");
        }

        String rawToken = UUID.randomUUID().toString();
        String tokenHash = hashToken(rawToken);

        UserInvite invite = UserInvite.builder()
                .gymId(gymId)
                .invitedBy(invitedByUserId)
                .email(request.email())
                .role(request.role())
                .firstName(request.firstName())
                .lastName(request.lastName())
                .token(tokenHash)
                .tokenHash(tokenHash)
                .status(InviteStatus.PENDING)
                .expiresAt(LocalDateTime.now().plusHours(72))
                .build();
        invite.setOrganisationId(gym.organisationId());

        userInviteRepository.save(invite);

        sendInviteEmail(invite, rawToken, gym.name(), inviter.getFullName());

        return InviteResponse.fromEntity(invite);
    }

    @Transactional(readOnly = true)
    public ValidateInviteResponse validateInvite(String token) {
        UserInvite invite = findByRawToken(token);

        GymDirectory.GymSummary gym = gymDirectory.getGymSummary(invite.getGymId());
        User inviter = userRepository.findById(invite.getInvitedBy())
                .orElseThrow(() -> new ResourceNotFoundException("User", invite.getInvitedBy().toString()));

        boolean expired = invite.isExpired() || invite.getStatus() != InviteStatus.PENDING;

        return new ValidateInviteResponse(
                token,
                invite.getEmail(),
                invite.getFirstName(),
                invite.getLastName(),
                invite.getRole(),
                gym.name(),
                inviter.getFullName(),
                invite.getOrganisationId(),
                invite.getGymId(),
                invite.getExpiresAt(),
                expired);
    }

    @Transactional
    public void acceptInvite(String token) {
        UserInvite invite = findByRawToken(token);

        if (invite.getStatus() != InviteStatus.PENDING) {
            throw new BadRequestException("Invite is not pending");
        }
        if (invite.isExpired()) {
            throw new BadRequestException("Invite has expired");
        }

        invite.setStatus(InviteStatus.ACCEPTED);
        invite.setAcceptedAt(LocalDateTime.now());
        userInviteRepository.save(invite);
    }

    @Transactional
    public InviteResponse resendInvite(UUID gymId, UUID inviteId, UUID userId) {
        UserInvite invite = userInviteRepository.findById(inviteId)
                .orElseThrow(() -> new ResourceNotFoundException("Invite", inviteId.toString()));
        if (!invite.getGymId().equals(gymId)) {
            throw new ResourceNotFoundException("Invite", inviteId.toString());
        }

        GymDirectory.GymSummary gym = gymDirectory.getGymSummary(invite.getGymId());
        verifyGymAccess(gym);
        User inviter = userRepository.findById(userId).orElseThrow();

        // Regenerate token/expiry
        String rawToken = UUID.randomUUID().toString();
        String tokenHash = hashToken(rawToken);
        invite.setToken(tokenHash);
        invite.setTokenHash(tokenHash);
        invite.setExpiresAt(LocalDateTime.now().plusHours(72));
        invite.setStatus(InviteStatus.PENDING);

        userInviteRepository.save(invite);

        sendInviteEmail(invite, rawToken, gym.name(), inviter.getFullName());

        return InviteResponse.fromEntity(invite);
    }

    @Transactional
    public void revokeInvite(UUID gymId, UUID inviteId) {
        UserInvite invite = userInviteRepository.findById(inviteId)
                .orElseThrow(() -> new ResourceNotFoundException("Invite", inviteId.toString()));
        if (!invite.getGymId().equals(gymId)) {
            throw new ResourceNotFoundException("Invite", inviteId.toString());
        }
        verifyGymAccess(gymDirectory.getGymSummary(invite.getGymId()));

        invite.setStatus(InviteStatus.REVOKED);
        userInviteRepository.save(invite);
    }

    public List<InviteResponse> getInvitesForGym(UUID gymId) {
        verifyGymAccess(gymDirectory.getGymSummary(gymId));
        return userInviteRepository.findByGymId(gymId).stream()
                .map(InviteResponse::fromEntity)
                .collect(Collectors.toList());
    }

    private UserInvite findByRawToken(String rawToken) {
        String tokenHash = hashToken(rawToken);
        return userInviteRepository.findByTokenHash(tokenHash)
                .or(() -> userInviteRepository.findByToken(rawToken))
                .orElseThrow(() -> new ResourceNotFoundException("Invite", "token", "[redacted]"));
    }

    private void verifyGymAccess(GymDirectory.GymSummary gym) {
        UUID currentTenant = TenantContext.getCurrentTenantId();
        if (currentTenant != null && !currentTenant.equals(gym.organisationId())) {
            throw new BadRequestException("The selected gym does not belong to your organisation");
        }
    }

    private void sendInviteEmail(UserInvite invite, String rawToken, String gymName, String inviterName) {
        String inviteLink = frontendUrl + "/invite?token=" + rawToken;
        RenderedEmail rendered = messageTemplateConfigApi.renderEmail(
                "EMAIL_USER_INVITE",
                invite.getOrganisationId(),
                Map.of(
                        "firstName", invite.getFirstName() != null ? invite.getFirstName() : "",
                        "inviterName", inviterName != null ? inviterName : "",
                        "gymName", gymName != null ? gymName : "",
                        "role", invite.getRole() != null ? invite.getRole().name() : "",
                        "inviteLink", inviteLink));
        if (!rendered.enabled()) {
            log.info("Skipping disabled email template EMAIL_USER_INVITE for invite {}", invite.getId());
            return;
        }
        emailService.sendHtmlEmail(invite.getEmail(), rendered.subject(), rendered.htmlBody());
    }

    private String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encodedhash = digest.digest(token.getBytes());
            return Base64.getEncoder().encodeToString(encodedhash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Error hashing token", e);
        }
    }
}
