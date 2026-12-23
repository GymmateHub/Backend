package com.gymmate.organisation.internal.infrastructure.web;

import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpHeaders;
import jakarta.servlet.http.HttpServletRequest;
import com.gymmate.shared.security.audit.SecurityAuditService;
import com.gymmate.shared.constants.AuditEventType;
import com.gymmate.organisation.internal.application.dto.DirectoryListingRequest;
import com.gymmate.organisation.internal.application.dto.CreateGymRequest;
import com.gymmate.organisation.internal.application.dto.CreateHubRequest;
import com.gymmate.organisation.internal.application.dto.OrganisationResponse;
import com.gymmate.organisation.internal.application.dto.OrganisationUpdateRequest;
import com.gymmate.organisation.internal.application.dto.OrganisationUsageResponse;
import com.gymmate.organisation.internal.application.dto.GymResponse;
import com.gymmate.organisation.internal.application.GymService;
import com.gymmate.organisation.internal.domain.Gym;
import com.gymmate.identity.api.dto.UserSummary;
import com.gymmate.identity.api.IdentityApi;
import com.gymmate.shared.security.TenantAwareUserDetails;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import com.gymmate.organisation.internal.application.OrganisationLimitService;
import com.gymmate.organisation.internal.application.OrganisationLimitService.OrganisationUsage;
import com.gymmate.organisation.internal.application.OrganisationService;
import com.gymmate.organisation.internal.domain.Organisation;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.multitenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * REST controller for organisation management operations.
 * Provides endpoints for managing the current user's organisation,
 * including details, usage stats, and gyms.
 */
@Slf4j
@RestController
@RequestMapping("/api/organisations")
@RequiredArgsConstructor
@Tag(name = "Organisations", description = "Organisation Management APIs")
public class OrganisationController {

    private final OrganisationService organisationService;
    private final OrganisationLimitService limitService;
    private final GymService gymService;
    private final IdentityApi identityApi;
    private final SecurityAuditService auditService;

    /**
     * Create a new organisation (Hub) for the authenticated owner.
     * This also creates a default subscription and links the user.
     */
    @PostMapping("/")
    @PreAuthorize("hasAuthority('org:billing')")
    @Operation(summary = "Create organisation", description = "Create a new organisation (Hub) for the authenticated user")
    public ResponseEntity<ApiResponse<OrganisationResponse>> createHub(
            @Valid @RequestBody CreateHubRequest request) {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof TenantAwareUserDetails)) {
            throw new DomainException("UNAUTHORIZED", "User must be authenticated to create an organisation");
        }

        TenantAwareUserDetails userDetails = (TenantAwareUserDetails) authentication.getPrincipal();
        UUID userId = userDetails.getUserId();

        UserSummary user = identityApi.findUser(userId)
                .orElseThrow(() -> new DomainException("USER_NOT_FOUND", "User not found"));

        if (user.organisationId() != null) {
            throw new DomainException("USER_ALREADY_HAS_ORG", "User already belongs to an organisation");
        }

        Organisation organisation = organisationService.createHub(
                request.name(),
                request.contactEmail(),
                user.id());

        OrganisationResponse response = OrganisationResponse.fromEntity(organisation);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(response, "Organisation created successfully"));
    }

    /**
     * Get the current organisation details.
     */
    @GetMapping("/current")
    @PreAuthorize("hasAuthority('org:view')")
    @Operation(summary = "Get current organisation", description = "Get details of the authenticated user's organisation")
    public ResponseEntity<ApiResponse<OrganisationResponse>> getCurrentOrganisation() {
        UUID organisationId = requireOrganisationId();

        Organisation organisation = organisationService.getById(organisationId);
        OrganisationResponse response = OrganisationResponse.fromEntity(organisation);

        return ResponseEntity.ok(ApiResponse.success(response));
    }

    /**
     * Update the current organisation details.
     */
    @PutMapping("/current")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Update current organisation", description = "Update details of the authenticated user's organisation")
    public ResponseEntity<ApiResponse<OrganisationResponse>> updateCurrentOrganisation(
            @Valid @RequestBody OrganisationUpdateRequest request) {

        UUID organisationId = requireOrganisationId();

        Organisation organisation = organisationService.updateDetails(
                organisationId,
                request.name(),
                request.contactEmail(),
                request.contactPhone(),
                request.billingEmail(),
                request.settings());

        OrganisationResponse response = OrganisationResponse.fromEntity(organisation);
        return ResponseEntity.ok(ApiResponse.success(response, "Organisation updated successfully"));
    }

    /**
     * List the organisation's gyms in the member app's public directory, or take them out.
     */
    @PutMapping("/current/directory-listing")
    @PreAuthorize("hasAuthority('org:billing')")
    @Operation(summary = "List in the public directory",
            description = "Owners only. While listed, anyone can read GET /api/directory/gyms/{code} without an "
                    + "account: the organisation's active gyms, brand, support contacts, classes, plan prices and "
                    + "trainers' names, photos and bios. Off by default.")
    public ResponseEntity<ApiResponse<OrganisationResponse>> updateDirectoryListing(
            @Valid @RequestBody DirectoryListingRequest request,
            @AuthenticationPrincipal TenantAwareUserDetails caller,
            HttpServletRequest http) {

        UUID organisationId = requireOrganisationId();
        Organisation organisation = organisationService.setDirectoryListed(organisationId, request.listed());
        auditService.logSecurityEvent(AuditEventType.DIRECTORY_LISTING_CHANGED, caller.getUserId(), caller.getEmail(),
                http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                (request.listed() ? "Listed organisation " : "Unlisted organisation ") + organisationId
                        + (request.listed() ? " in" : " from") + " the public directory",
                Map.of("organisationId", organisationId.toString(), "listed", request.listed()));
        return ResponseEntity.ok(ApiResponse.success(OrganisationResponse.fromEntity(organisation),
                request.listed() ? "Your gyms are in the directory" : "Your gyms are no longer in the directory"));
    }

    /**
     * Get usage statistics for the current organisation.
     * Shows current resource usage vs subscription limits.
     */
    @GetMapping("/current/usage")
    @PreAuthorize("hasAuthority('org:billing')")
    @Operation(summary = "Get organisation usage", description = "Get usage statistics (gyms, members, staff) vs subscription limits")
    public ResponseEntity<ApiResponse<OrganisationUsageResponse>> getOrganisationUsage() {
        UUID organisationId = requireOrganisationId();

        OrganisationUsage usage = limitService.getUsage(organisationId);
        OrganisationUsageResponse response = OrganisationUsageResponse.fromUsage(usage);

        return ResponseEntity.ok(ApiResponse.success(response));
    }

    /**
     * Get all gyms in the current organisation.
     */
    @GetMapping("/current/gyms")
    @PreAuthorize("hasAuthority('org:view')")
    @Operation(summary = "Get organisation gyms", description = "Get all gyms belonging to the current organisation")
    public ResponseEntity<ApiResponse<List<GymResponse>>> getOrganisationGyms() {
        UUID organisationId = requireOrganisationId();

        List<GymResponse> gyms = gymService.getGymsByOrganisation(organisationId)
                .stream()
                .map(GymResponse::fromEntity)
                .toList();

        return ResponseEntity.ok(ApiResponse.success(gyms));
    }

    /**
     * Get only active gyms in the current organisation.
     */
    @GetMapping("/current/gyms/active")
    @PreAuthorize("hasAuthority('org:view')")
    @Operation(summary = "Get active organisation gyms", description = "Get all active gyms belonging to the current organisation")
    public ResponseEntity<ApiResponse<List<GymResponse>>> getActiveOrganisationGyms() {
        UUID organisationId = requireOrganisationId();

        List<GymResponse> gyms = gymService.getActiveGymsByOrganisation(organisationId)
                .stream()
                .map(GymResponse::fromEntity)
                .toList();

        return ResponseEntity.ok(ApiResponse.success(gyms));
    }

    /**
     * Create a new gym in the current organisation.
     * Checks subscription limits before creating.
     */
    @PostMapping("/current/gyms")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Create a new gym", description = "Create a new gym location within the current organisation")
    public ResponseEntity<ApiResponse<GymResponse>> createGym(
            @Valid @RequestBody CreateGymRequest request) {

        UUID organisationId = requireOrganisationId();

        // Check if organisation can create more gyms
        limitService.checkCanCreateGym(organisationId);

        // Create the gym
        Gym gym = new Gym(
                request.name(),
                request.description(),
                request.contactEmail(),
                request.contactPhone(),
                organisationId);

        // Set optional fields
        if (request.address() != null) {
            gym.setAddress(request.address());
        }
        if (request.city() != null) {
            gym.setCity(request.city());
        }
        if (request.state() != null) {
            gym.setState(request.state());
        }
        if (request.country() != null) {
            gym.setCountry(request.country());
        }
        if (request.postalCode() != null) {
            gym.setPostalCode(request.postalCode());
        }
        if (request.timezone() != null) {
            gym.setTimezone(request.timezone());
        }
        if (request.currency() != null) {
            gym.setCurrency(request.currency());
        }

        Gym savedGym = gymService.saveGym(gym);

        log.info("Created new gym '{}' (ID: {}) for organisation {}",
                savedGym.getName(), savedGym.getId(), organisationId);

        GymResponse response = GymResponse.fromEntity(savedGym);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(response, "Gym created successfully"));
    }

    /**
     * Complete onboarding for the current organisation.
     */
    @PostMapping("/current/complete-onboarding")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Complete onboarding", description = "Mark the organisation's onboarding as complete")
    public ResponseEntity<ApiResponse<OrganisationResponse>> completeOnboarding() {
        UUID organisationId = requireOrganisationId();

        Organisation organisation = organisationService.completeOnboarding(organisationId);
        OrganisationResponse response = OrganisationResponse.fromEntity(organisation);

        return ResponseEntity.ok(ApiResponse.success(response, "Onboarding completed successfully"));
    }

    /**
     * Helper method to get and validate organisation ID from tenant context.
     */
    private UUID requireOrganisationId() {
        UUID organisationId = TenantContext.getCurrentTenantId();
        if (organisationId == null) {
            throw new DomainException("NO_ORGANISATION_CONTEXT",
                    "No organisation context found. Please ensure you are authenticated.");
        }
        return organisationId;
    }
}
