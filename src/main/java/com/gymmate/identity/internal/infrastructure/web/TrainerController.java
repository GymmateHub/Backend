package com.gymmate.identity.internal.infrastructure.web;

import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.CurrentUser;
import com.gymmate.shared.security.Permission;
import com.gymmate.shared.security.TenantAwareUserDetails;
import com.gymmate.identity.internal.application.dto.TeamTrainerResponse;
import com.gymmate.identity.internal.application.dto.TrainerCreateRequest;
import com.gymmate.identity.internal.application.dto.TrainerProfileUpdateRequest;
import com.gymmate.identity.internal.application.dto.TrainerResponse;
import com.gymmate.identity.internal.application.dto.TrainerUpdateRequest;
import com.gymmate.identity.internal.application.TrainerService;
import com.gymmate.identity.internal.domain.Trainer;
import com.gymmate.identity.internal.domain.TrainerProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * REST controller for trainer management operations.
 */
@RestController
@RequestMapping("/api/trainers")
@RequiredArgsConstructor
@Tag(name = "Trainer", description = "Trainer management operations")
public class TrainerController {

    private final TrainerService trainerService;

    @PostMapping

    @PreAuthorize("hasAuthority('staff:manage')")
    @Operation(summary = "Create trainer", description = "Create a new trainer profile")
    public ResponseEntity<ApiResponse<TrainerResponse>> createTrainer(@Valid @RequestBody TrainerCreateRequest request) {
        Trainer trainer = trainerService.createTrainer(
                request.userId(),
                request.specializations(),
                request.bio(),
                request.hourlyRate(),
                request.commissionRate(),
                request.hireDate(),
                request.employmentType(),
                null
        );
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(response, "Trainer created successfully"));
    }

    /**
     * The organisation's trainers as members see them: name, photo, bio, specializations,
     * certifications and whether they take clients. The staff-only reads below return pay and
     * employment details and need members:view.
     */
    @GetMapping("/team")
    @PreAuthorize("hasAuthority('classes:view')")
    @Operation(summary = "Get my gym's trainers",
            description = "Active trainers of the caller's organisation, sorted by first then last name, with "
                    + "only member-safe fields. id is the trainer id that class schedules reference as trainerId.")
    public ResponseEntity<ApiResponse<List<TeamTrainerResponse>>> getTeam() {
        return ResponseEntity.ok(ApiResponse.success(trainerService.findTeam(TenantContext.getCurrentTenantId())));
    }

    @GetMapping("/{id}")

    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<TrainerResponse>> getTrainerById(@PathVariable UUID id) {
        Trainer trainer = trainerService.findById(id);
        // Tenant isolation: findById bypasses Hibernate @Filter
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null && trainer.getOrganisationId() != null
                && !tenantId.equals(trainer.getOrganisationId())) {
            return ResponseEntity.status(403)
                    .body(ApiResponse.error("You do not have permission to access this trainer"));
        }
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @GetMapping("/user/{userId}")

    @PreAuthorize("hasAuthority('members:view')")
    public ResponseEntity<ApiResponse<TrainerResponse>> getTrainerByUserId(@PathVariable UUID userId) {
        Trainer trainer = trainerService.findByUserId(userId);
        // Tenant isolation: findByUserId may bypass Hibernate @Filter
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null && trainer.getOrganisationId() != null
                && !tenantId.equals(trainer.getOrganisationId())) {
            return ResponseEntity.status(403)
                    .body(ApiResponse.error("You do not have permission to access this trainer"));
        }
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @GetMapping

    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get all trainers", description = "Get all trainers in the current organisation")
    public ResponseEntity<ApiResponse<List<TrainerResponse>>> getAllTrainers(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails) {
        UUID organisationId = TenantContext.getCurrentTenantId();
        List<Trainer> trainers = trainerService.findAllByOrganisation(organisationId);
        List<TrainerResponse> responses = trainers.stream()
                .map(TrainerResponse::fromEntity)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(responses));
    }

    @GetMapping("/available")

    @PreAuthorize("hasAuthority('members:view')")
    @Operation(summary = "Get available trainers", description = "Get active trainers accepting clients in the current organisation")
    public ResponseEntity<ApiResponse<List<TrainerResponse>>> getAvailableTrainers(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails) {
        UUID organisationId = TenantContext.getCurrentTenantId();
        List<Trainer> trainers = trainerService.findActiveAndAcceptingClients(organisationId);
        List<TrainerResponse> responses = trainers.stream()
                .map(TrainerResponse::fromEntity)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(responses));
    }

    @GetMapping("/user/{userId}/profile")
    @PreAuthorize("hasAnyAuthority('staff:view', 'classes:teach')")
    @Operation(summary = "Get a trainer's public profile",
            description = "What members see of the trainer: photo, bio, specializations and certifications. No pay details.")
    public ResponseEntity<ApiResponse<TeamTrainerResponse>> getProfile(@PathVariable UUID userId) {
        return ResponseEntity.ok(ApiResponse.success(trainerService.findProfile(userId)));
    }

    @PutMapping("/user/{userId}/profile")
    @PreAuthorize("hasAnyAuthority('staff:manage', 'classes:teach')")
    @Operation(summary = "Replace a trainer's public profile",
            description = "Trainers may only change their own. Every field is replaced: null or blank clears the "
                    + "photo or bio, [] clears a list. The photo is an https link of at most 500 characters.")
    public ResponseEntity<ApiResponse<TeamTrainerResponse>> updateProfile(
            @PathVariable UUID userId, @Valid @RequestBody TrainerProfileUpdateRequest request) {
        requireSelfOr(Permission.STAFF_MANAGE, userId);
        TeamTrainerResponse response = trainerService.updateProfile(userId, TrainerProfile.of(
                request.profilePhotoUrl(), request.bio(), request.specializations(), request.certifications()));
        return ResponseEntity.ok(ApiResponse.success(response, "Trainer profile updated"));
    }

    @PutMapping("/{id}/rate")

    @PreAuthorize("hasAuthority('staff:manage')")
    public ResponseEntity<ApiResponse<TrainerResponse>> updateRate(
            @PathVariable UUID id,
            @Valid @RequestBody TrainerUpdateRequest request) {
        Trainer trainer = trainerService.updateRate(id, request.hourlyRate(), request.commissionRate());
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.ok(ApiResponse.success(response, "Rate updated successfully"));
    }

    @PatchMapping("/{id}/toggle-accepting")

    @PreAuthorize("hasAnyAuthority('classes:manage', 'classes:teach')")
    @Operation(summary = "Toggle accepting clients", description = "A trainer may only change their own")
    public ResponseEntity<ApiResponse<TrainerResponse>> toggleAcceptingClients(@PathVariable UUID id) {
        requireSelfOr(Permission.CLASSES_MANAGE, trainerService.findById(id).getUserId());
        Trainer trainer = trainerService.toggleAcceptingClients(id);
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.ok(ApiResponse.success(response, "Accepting clients status toggled"));
    }

    @PatchMapping("/{id}/activate")

    @PreAuthorize("hasAuthority('staff:manage')")
    public ResponseEntity<ApiResponse<TrainerResponse>> activate(@PathVariable UUID id) {
        Trainer trainer = trainerService.activate(id);
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.ok(ApiResponse.success(response, "Trainer activated successfully"));
    }

    @PatchMapping("/{id}/deactivate")

    @PreAuthorize("hasAuthority('staff:manage')")
    public ResponseEntity<ApiResponse<TrainerResponse>> deactivate(@PathVariable UUID id) {
        Trainer trainer = trainerService.deactivate(id);
        TrainerResponse response = TrainerResponse.fromEntity(trainer);
        return ResponseEntity.ok(ApiResponse.success(response, "Trainer deactivated successfully"));
    }

    /** Lets the trainer whose account is {@code userId} through, and anyone holding {@code permission}. */
    private static void requireSelfOr(Permission permission, UUID userId) {
        boolean permitted = CurrentUser.requirePrincipal().getAuthorities().stream()
                .anyMatch(a -> permission.authority().equals(a.getAuthority()));
        if (!permitted && !CurrentUser.requireUserId().equals(userId)) {
            throw new AccessDeniedException("Trainers can only change their own profile");
        }
    }
}
