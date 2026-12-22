package com.gymmate.identity.internal.infrastructure.web;

import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.CurrentUser;
import com.gymmate.identity.internal.application.dto.MemberCreateRequest;
import com.gymmate.identity.internal.application.dto.MemberInviteResponse;
import com.gymmate.identity.internal.application.dto.MemberResponse;
import com.gymmate.identity.internal.application.dto.MemberUpdateRequest;
import com.gymmate.identity.internal.application.MemberInviteService;
import com.gymmate.identity.internal.application.MemberService;
import com.gymmate.identity.api.spi.MemberLimitGuard;
import com.gymmate.identity.internal.domain.Member;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.shared.constants.MemberStatus;
import com.gymmate.identity.internal.application.port.MemberRepository;
import com.gymmate.identity.internal.application.port.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * REST controller for member management operations.
 */
@Slf4j
@RestController
@RequestMapping("/api/members")
@RequiredArgsConstructor
@Tag(name = "Members", description = "Member Management APIs")
public class MemberController {

    private final MemberService memberService;
    private final MemberInviteService memberInviteService;
    private final MemberRepository memberRepository;
    private final UserRepository userRepository;
    private final MemberLimitGuard limitService;

    private MemberResponse mapWithUser(Member member) {
        User user = null;
        if (member.getUserId() != null) {
            user = userRepository.findById(member.getUserId()).orElse(null);
        }
        return MemberResponse.fromEntity(member, user);
    }

    private List<MemberResponse> mapWithUsers(List<Member> members) {
        if (members == null || members.isEmpty()) return Collections.emptyList();
        Set<UUID> userIds = members.stream()
                .map(Member::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<UUID, User> userMap = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        return members.stream()
                .map(m -> MemberResponse.fromEntity(m, userMap.get(m.getUserId())))
                .toList();
    }

    /**
     * Create a new member profile.
     * Checks organisation member limit before creating.
     */
    @PostMapping
    @PreAuthorize("hasAuthority('members:manage')")
    @Operation(summary = "Create member", description = "Create a new member profile")
    public ResponseEntity<ApiResponse<MemberResponse>> createMember(@Valid @RequestBody MemberCreateRequest request) {
        // Check organisation member limit
        UUID organisationId = TenantContext.getCurrentTenantId();
        if (organisationId != null) {
            limitService.checkCanAddMember(organisationId);
        }

        Member member;
        if (request.email() != null && !request.email().isBlank()) {
            member = memberService.createMemberWithDetails(
                    request.email(),
                    request.firstName(),
                    request.lastName(),
                    request.phone(),
                    request.gymId(),
                    request.membershipNumber()
            );
        } else if (request.userId() != null) {
            member = memberService.createMember(request.userId(), request.gymId(), request.membershipNumber());
        } else {
            throw new DomainException("MEMBER_IDENTITY_REQUIRED", "Either email and name or userId must be provided");
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(mapWithUser(member), "Member created successfully"));
    }

    /**
     * The signed-in member's own profile.
     * Members hold {@code self:service}, not {@code members:view}, so this is how the member app
     * learns the member id that subscribe, bookings and memberships take. The member is resolved
     * from the authenticated principal, never from a parameter, so it can only return the
     * caller's own record. 404 when the user has no member profile.
     */
    @GetMapping("/me")
    @PreAuthorize("hasAuthority('self:service')")
    @Operation(summary = "Get my member profile", description = "The signed-in member's own profile")
    public ResponseEntity<ApiResponse<MemberResponse>> getMyProfile() {
        Member member = memberService.findByUserId(CurrentUser.requireUserId());
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member)));
    }

    /**
     * Get member by ID.
     * SECURITY: Validates the fetched member belongs to the caller's organisation.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<MemberResponse>> getMemberById(@PathVariable UUID id) {
        Member member = memberService.findById(id);
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null && member.getOrganisationId() != null
                && !tenantId.equals(member.getOrganisationId())) {
            return ResponseEntity.status(403)
                    .body(ApiResponse.error("You do not have permission to access this member"));
        }
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member)));
    }

    /**
     * Get member by user ID.
     * SECURITY: Validates the fetched member belongs to the caller's organisation.
     */
    @GetMapping("/user/{userId}")
    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<MemberResponse>> getMemberByUserId(@PathVariable UUID userId) {
        Member member = memberService.findByUserId(userId);
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null && member.getOrganisationId() != null
                && !tenantId.equals(member.getOrganisationId())) {
            return ResponseEntity.status(403)
                    .body(ApiResponse.error("You do not have permission to access this member"));
        }
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member)));
    }

    /**
     * Get member by membership number.
     * SECURITY: Validates the fetched member belongs to the caller's organisation.
     */
    @GetMapping("/membership-number/{number}")
    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<MemberResponse>> getMemberByMembershipNumber(@PathVariable String number) {
        Member member = memberService.findByMembershipNumber(number);
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null && member.getOrganisationId() != null
                && !tenantId.equals(member.getOrganisationId())) {
            return ResponseEntity.status(403)
                    .body(ApiResponse.error("You do not have permission to access this member"));
        }
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member)));
    }

    /**
     * Get all members in current organisation.
     */
    @GetMapping
    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get all members", description = "Get all members in the current organisation")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getAllMembers() {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        List<Member> members = memberRepository.findByOrganisationId(organisationId);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }

    /**
     * Get members by gym ID within the organisation.
     */
    @GetMapping("/gym/{gymId}")
    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get members by gym", description = "Get all members for a specific gym")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getMembersByGym(@PathVariable UUID gymId) {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        List<Member> members = memberRepository.findByOrganisationIdAndGymId(organisationId, gymId);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }

    /**
     * Get all members across organisation (organisation-scoped).
     */
    @GetMapping("/organisation")
    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get organisation members", description = "Get all members across all gyms in the organisation")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getOrganisationMembers() {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        List<Member> members = memberRepository.findByOrganisationId(organisationId);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }

    /**
     * Get active members.
     */
    @GetMapping("/active")
    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get active members", description = "Get all active members in current organisation")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getActiveMembers() {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        List<Member> members = memberRepository.findByOrganisationIdAndStatus(organisationId, MemberStatus.ACTIVE);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }

    /**
     * Get members by status.
     */
    @GetMapping("/status/{status}")
    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get members by status", description = "Get members by status in current organisation")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getMembersByStatus(@PathVariable MemberStatus status) {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        List<Member> members = memberRepository.findByOrganisationIdAndStatus(organisationId, status);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }

    /**
     * Get members without waiver.
     */
    @GetMapping("/without-waiver")
    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get members without waiver", description = "Get members who haven't signed waiver in current organisation")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getMembersWithoutWaiver() {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        List<Member> members = memberRepository.findByOrganisationIdAndWaiverSignedFalse(organisationId);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }

    /**
     * Update member emergency contact.
     */
    /**
     * Emails the member their sign-in email, a new temporary password and where to get the member
     * app. Signing in with the temporary password makes the app ask for a new one before anything
     * else. Only for members who haven't started using the app with their own password; an earlier
     * temporary password stops working. At most once a minute per member.
     */
    @PostMapping("/{id}/invite")
    @PreAuthorize("hasAuthority('members:manage')")
    @Operation(summary = "Send app login details",
            description = "Emails the member a temporary password and the member app's download link. "
                    + "404 for a member of another organisation; 409 when the member already signs in with "
                    + "their own password; 429 when details were sent less than a minute ago.")
    public ResponseEntity<ApiResponse<MemberInviteResponse>> sendLoginDetails(@PathVariable UUID id) {
        MemberInviteResponse sent = memberInviteService.sendLoginDetails(id);
        return ResponseEntity.ok(ApiResponse.success(sent, "Login details sent to " + sent.email()));
    }

    @PutMapping("/{id}/emergency-contact")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> updateEmergencyContact(
            @PathVariable UUID id,
            @Valid @RequestBody MemberUpdateRequest request) {
        Member member = memberService.updateEmergencyContact(
                id,
                request.emergencyContactName(),
                request.emergencyContactPhone(),
                request.emergencyContactRelationship()
        );
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Emergency contact updated successfully"));
    }

    /**
     * Sign waiver.
     */
    @PatchMapping("/{id}/sign-waiver")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> signWaiver(@PathVariable UUID id) {
        Member member = memberService.signWaiver(id);
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Waiver signed successfully"));
    }

    /**
     * Update health information.
     */
    @PutMapping("/{id}/health-info")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> updateHealthInfo(
            @PathVariable UUID id,
            @Valid @RequestBody MemberUpdateRequest request) {
        Member member = memberService.updateHealthInfo(
                id,
                request.medicalConditions(),
                request.allergies(),
                request.medications()
        );
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Health information updated successfully"));
    }

    /**
     * Update fitness goals.
     */
    @PutMapping("/{id}/fitness-goals")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> updateFitnessGoals(
            @PathVariable UUID id,
            @Valid @RequestBody MemberUpdateRequest request) {
        Member member = memberService.updateFitnessGoals(
                id,
                request.fitnessGoals(),
                request.experienceLevel()
        );
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Fitness goals updated successfully"));
    }

    /**
     * Activate member.
     */
    @PatchMapping("/{id}/activate")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> activate(@PathVariable UUID id) {
        Member member = memberService.activate(id);
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Member activated successfully"));
    }

    /**
     * Suspend member.
     */
    @PatchMapping("/{id}/suspend")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> suspend(@PathVariable UUID id) {
        Member member = memberService.suspend(id);
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Member suspended successfully"));
    }

    /**
     * Cancel member.
     */
    @PatchMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<ApiResponse<MemberResponse>> cancel(@PathVariable UUID id) {
        Member member = memberService.cancel(id);
        return ResponseEntity.ok(ApiResponse.success(mapWithUser(member), "Member cancelled successfully"));
    }

    /**
     * Get member count by status within current organisation.
     */
    @GetMapping("/count/status/{status}")
    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<Long>> countByStatus(@PathVariable MemberStatus status) {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        long count = memberService.countByStatus(organisationId, status);
        return ResponseEntity.ok(ApiResponse.success(count));
    }

    /**
     * Get new members after a specific date within current organisation.
     */
    @GetMapping("/new-since/{date}")
    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<List<MemberResponse>>> getNewMembers(@PathVariable String date) {
        UUID organisationId = TenantContext.requireCurrentTenantId();
        LocalDate afterDate = LocalDate.parse(date);
        List<Member> members = memberService.findNewMembers(organisationId, afterDate);
        return ResponseEntity.ok(ApiResponse.success(mapWithUsers(members)));
    }
}
