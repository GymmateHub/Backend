package com.gymmate.notification.internal.infrastructure.web;

import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.notification.internal.application.dto.EmailSuppressionLookupRequest;
import com.gymmate.notification.internal.application.dto.EmailSuppressionStatus;
import com.gymmate.notification.internal.application.dto.EmailUnblockRequest;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Lets platform support see why an address gets no email, and unblock it.
 *
 * <p>Both routes take the address in the body: in the URL it would end up in access logs, and
 * {@code RateLimitingService} matches its per-route limits on the exact path. Every call is
 * written to the security audit log.
 */
@RestController
@RequestMapping("/api/admin/email-suppressions")
@RequiredArgsConstructor
@Tag(name = "Admin", description = "Platform Administration APIs")
public class EmailSuppressionAdminController {

    private final EmailSuppressionService suppressionService;
    private final SecurityAuditService auditService;

    @PostMapping("/lookup")
    @PreAuthorize("hasAuthority('platform:admin')")
    @Operation(summary = "Look up a blocked email address",
            description = "Shows whether emails to an address are being skipped, and why")
    public ResponseEntity<ApiResponse<EmailSuppressionStatus>> lookup(
            @Valid @RequestBody EmailSuppressionLookupRequest body,
            @AuthenticationPrincipal TenantAwareUserDetails admin,
            HttpServletRequest request) {
        EmailSuppressionStatus status = suppressionService.lookup(body.email());
        audit(AuditEventType.DATA_ACCESS, admin, request, "Looked up email suppression",
                Map.of("targetEmail", status.email(), "blocked", status.blocked()));
        return ResponseEntity.ok(ApiResponse.success(status));
    }

    @PostMapping("/unblock")
    @PreAuthorize("hasAuthority('platform:admin')")
    @Operation(summary = "Unblock an email address",
            description = "Lets an address receive email again. If the block came from Resend, also remove the "
                    + "address from the suppression list in the Resend dashboard, or Resend keeps skipping it")
    public ResponseEntity<ApiResponse<EmailSuppressionStatus>> unblock(
            @Valid @RequestBody EmailUnblockRequest body,
            @AuthenticationPrincipal TenantAwareUserDetails admin,
            HttpServletRequest request) {
        EmailSuppressionStatus removed = suppressionService.unblock(body.email(), admin.getUserId().toString());
        List<String> reasons = removed.entries().stream().map(entry -> entry.reason().name()).toList();
        audit(AuditEventType.EMAIL_UNBLOCKED, admin, request, "Unblocked email address",
                Map.of("targetEmail", removed.email(), "blockedFor", reasons, "reason", body.reason()));
        return ResponseEntity.ok(ApiResponse.success(
                new EmailSuppressionStatus(removed.email(), false, List.of()), "Email address unblocked"));
    }

    private void audit(AuditEventType type, TenantAwareUserDetails admin, HttpServletRequest request,
                       String details, Map<String, Object> metadata) {
        auditService.logSecurityEvent(type, admin.getUserId(), admin.getEmail(), request.getRemoteAddr(),
                request.getHeader(HttpHeaders.USER_AGENT), details, metadata);
    }
}
