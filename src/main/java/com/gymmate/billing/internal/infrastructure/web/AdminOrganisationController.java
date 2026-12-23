package com.gymmate.billing.internal.infrastructure.web;

import com.gymmate.billing.internal.application.SubscriptionService;
import com.gymmate.billing.internal.application.dto.AdminChangePlanRequest;
import com.gymmate.billing.internal.application.dto.AdminOrganisationResponse;
import com.gymmate.billing.internal.application.mapper.SubscriptionMapper;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.shared.constants.AuditEventType;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.security.TenantAwareUserDetails;
import com.gymmate.shared.security.audit.SecurityAuditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** Lets a platform admin see an organisation's plan and usage, and change its plan without Stripe. */
@RestController
@RequestMapping("/api/admin/organisations/{organisationId}")
@RequiredArgsConstructor
@Tag(name = "Admin", description = "Platform Administration APIs")
public class AdminOrganisationController {

    private final SubscriptionService subscriptionService;
    private final OrganisationApi organisationApi;
    private final SubscriptionMapper mapper;
    private final SecurityAuditService auditService;

    @GetMapping
    @PreAuthorize("hasAuthority('platform:admin')")
    @Operation(summary = "Get an organisation", description = "Its details, usage, limits and subscription")
    public ResponseEntity<ApiResponse<AdminOrganisationResponse>> getOrganisation(@PathVariable UUID organisationId) {
        return ResponseEntity.ok(ApiResponse.success(toResponse(organisationId)));
    }

    @PutMapping("/plan")
    @PreAuthorize("hasAuthority('platform:admin')")
    @Operation(summary = "Change an organisation's plan",
            description = "Takes effect at once, without Stripe. Refused when Stripe bills the organisation.")
    public ResponseEntity<ApiResponse<AdminOrganisationResponse>> changePlan(
            @PathVariable UUID organisationId,
            @Valid @RequestBody AdminChangePlanRequest body,
            @AuthenticationPrincipal TenantAwareUserDetails admin,
            HttpServletRequest request) {
        subscriptionService.changePlanByAdmin(organisationId, body.tierName(), body.expiresAt());

        auditService.logSecurityEvent(AuditEventType.PLAN_CHANGED, admin.getUserId(), admin.getEmail(),
                request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT), "Changed an organisation's plan",
                Map.of("organisationId", organisationId, "tier", body.tierName()));
        return ResponseEntity.ok(ApiResponse.success(toResponse(organisationId), "Plan updated"));
    }

    private AdminOrganisationResponse toResponse(UUID organisationId) {
        return new AdminOrganisationResponse(
                organisationApi.getOrganisationDetails(organisationId),
                subscriptionService.findSubscription(organisationId).map(mapper::toResponse).orElse(null));
    }
}
