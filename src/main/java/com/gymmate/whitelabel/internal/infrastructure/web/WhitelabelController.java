package com.gymmate.whitelabel.internal.infrastructure.web;

import com.gymmate.whitelabel.internal.application.dto.BrandResponse;
import com.gymmate.whitelabel.internal.application.dto.SmtpTestRequest;
import com.gymmate.whitelabel.internal.application.dto.TestConnectionResponse;
import com.gymmate.whitelabel.internal.application.dto.WhatsAppTestRequest;
import com.gymmate.whitelabel.internal.application.dto.WhitelabelSettingsRequest;
import com.gymmate.whitelabel.internal.application.dto.WhitelabelSettingsResponse;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.TenantAwareUserDetails;
import com.gymmate.whitelabel.internal.infrastructure.integration.DynamicMailSenderFactory;
import com.gymmate.whitelabel.internal.application.WhitelabelSettingsService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * REST controller for managing Whitelabel branding, custom SMTP, WhatsApp credentials,
 * and Newsletter provider API keys for Organisations and Gyms.
 */
@Slf4j
@RestController
@RequestMapping("/api/whitelabel")
@RequiredArgsConstructor
@Tag(name = "Whitelabeling", description = "Whitelabeling, Custom SMTP, WhatsApp & Newsletter Settings APIs")
public class WhitelabelController {

    private final WhitelabelSettingsService whitelabelSettingsService;
    private final DynamicMailSenderFactory mailSenderFactory;

    /**
     * The caller's brand, readable by any signed-in user of the organisation (members included),
     * so clients can theme themselves after sign-in.
     */
    @GetMapping("/brand")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get my gym's brand", description = """
            Brand of the caller's organisation and current gym (the access token's gym claim, \
            else the X-Gym-Id header), for theming a client after sign-in. Any signed-in user \
            may call it, members included.

            Each field is the gym's value when set, otherwise the organisation's. Every field may \
            be null, and when nothing is configured every field is null (still 200). Colours are \
            uppercase #RRGGBB, or null when the stored value is not a hex colour. Contains no \
            SMTP, WhatsApp, newsletter or credential settings.""")
    public ResponseEntity<ApiResponse<BrandResponse>> getMyBrand(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails) {
        UUID organisationId = requireOrganisationId(userDetails);
        BrandResponse response = whitelabelSettingsService.getBrand(organisationId, TenantContext.getCurrentGymId());
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    /**
     * Get Organisation Whitelabel settings.
     */
    @GetMapping("/organisation")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Get Organisation Whitelabel settings")
    public ResponseEntity<ApiResponse<WhitelabelSettingsResponse>> getOrganisationSettings(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails) {
        UUID organisationId = requireOrganisationId(userDetails);
        WhitelabelSettingsResponse response = whitelabelSettingsService.getOrganisationSettingsResponse(organisationId);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    /**
     * Update Organisation Whitelabel settings.
     */
    @PutMapping("/organisation")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Update Organisation Whitelabel settings (Branding, SMTP, WhatsApp, Newsletter)")
    public ResponseEntity<ApiResponse<WhitelabelSettingsResponse>> updateOrganisationSettings(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails,
            @Valid @RequestBody WhitelabelSettingsRequest request) {
        UUID organisationId = requireOrganisationId(userDetails);
        WhitelabelSettingsResponse response = whitelabelSettingsService.saveOrganisationSettings(organisationId, request);
        return ResponseEntity.ok(ApiResponse.success(response, "Organisation whitelabel settings saved successfully"));
    }

    /**
     * Get Gym Whitelabel settings.
     */
    @GetMapping("/gyms/{gymId}")
    @PreAuthorize("hasAuthority('org:view')")
    @Operation(summary = "Get Gym Whitelabel settings")
    public ResponseEntity<ApiResponse<WhitelabelSettingsResponse>> getGymSettings(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails,
            @PathVariable UUID gymId) {
        UUID organisationId = requireOrganisationId(userDetails);
        WhitelabelSettingsResponse response = whitelabelSettingsService.getGymSettingsResponse(organisationId, gymId);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    /**
     * Update Gym Whitelabel settings.
     */
    @PutMapping("/gyms/{gymId}")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Update Gym Whitelabel settings")
    public ResponseEntity<ApiResponse<WhitelabelSettingsResponse>> updateGymSettings(
            @AuthenticationPrincipal TenantAwareUserDetails userDetails,
            @PathVariable UUID gymId,
            @Valid @RequestBody WhitelabelSettingsRequest request) {
        UUID organisationId = requireOrganisationId(userDetails);
        WhitelabelSettingsResponse response = whitelabelSettingsService.saveGymSettings(organisationId, gymId, request);
        return ResponseEntity.ok(ApiResponse.success(response, "Gym whitelabel settings saved successfully"));
    }

    /**
     * Test Custom SMTP credentials.
     */
    @PostMapping("/test-smtp")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Test custom SMTP configuration", description = "Validates custom SMTP settings by attempting to send a test email")
    public ResponseEntity<ApiResponse<TestConnectionResponse>> testSmtpConnection(
            @Valid @RequestBody SmtpTestRequest request) {
        try {
            mailSenderFactory.testSmtpConnection(
                    request.smtpHost(),
                    request.smtpPort(),
                    request.smtpUsername(),
                    request.smtpPassword(),
                    request.smtpSecurity(),
                    request.fromEmail(),
                    request.recipientEmail());

            return ResponseEntity.ok(ApiResponse.success(
                    TestConnectionResponse.success("SMTP connection test succeeded! Test email sent to " + request.recipientEmail())));
        } catch (Exception e) {
            log.error("SMTP test failed: {}", e.getMessage());
            return ResponseEntity.ok(ApiResponse.success(
                    TestConnectionResponse.failure("SMTP test failed",
                            "Could not verify SMTP connection. Please check your host, port, security mode, and credentials.")));
        }
    }

    /**
     * Test WhatsApp credentials.
     */
    @PostMapping("/test-whatsapp")
    @PreAuthorize("hasAuthority('org:manage')")
    @Operation(summary = "Test WhatsApp credentials", description = "Validates WhatsApp Business API credentials by sending a test message")
    public ResponseEntity<ApiResponse<TestConnectionResponse>> testWhatsAppConnection(
            @Valid @RequestBody WhatsAppTestRequest request) {
        try {
            whitelabelSettingsService.sendWhatsAppMessage(
                    request.whatsappProvider(),
                    request.whatsappPhoneNumberId(),
                    request.whatsappApiKey(),
                    request.recipientPhoneNumber(),
                    "GymMate Whitelabel WhatsApp Test: Your credentials are valid!"
            );

            return ResponseEntity.ok(ApiResponse.success(
                    TestConnectionResponse.success("WhatsApp test message sent successfully to " + request.recipientPhoneNumber())));
        } catch (Exception e) {
            log.error("WhatsApp test failed: {}", e.getMessage());
            return ResponseEntity.ok(ApiResponse.success(
                    TestConnectionResponse.failure("WhatsApp test failed",
                            "Could not send WhatsApp test message. Please verify your Phone Number ID and API key.")));
        }
    }

    private UUID requireOrganisationId(TenantAwareUserDetails userDetails) {
        if (userDetails != null && TenantContext.getCurrentTenantId() != null) {
            return TenantContext.getCurrentTenantId();
        }
        UUID orgId = TenantContext.getCurrentTenantId();
        if (orgId == null) {
            throw new DomainException("NO_ORGANISATION_CONTEXT", "Organisation context required");
        }
        return orgId;
    }
}
