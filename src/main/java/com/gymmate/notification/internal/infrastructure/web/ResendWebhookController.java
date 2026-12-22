package com.gymmate.notification.internal.infrastructure.web;

import com.gymmate.notification.internal.application.ResendWebhookService;
import com.gymmate.notification.internal.application.ResendWebhookVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public webhook endpoint for Resend delivery events. The signature is the authentication. */
@RestController
@RequestMapping("/api/webhooks/resend")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Resend Webhooks", description = "Webhook endpoint for Resend deliverability events")
public class ResendWebhookController {

    private final ResendWebhookVerifier verifier;
    private final ResendWebhookService webhookService;

    /** Takes the raw bytes, because the signature covers the body exactly as sent. */
    @PostMapping("/events")
    @Operation(summary = "Resend Event Webhook", description = "Processes signed Resend bounce and complaint events")
    public ResponseEntity<String> handleEvent(
            @RequestHeader(value = "svix-id", required = false) String id,
            @RequestHeader(value = "svix-timestamp", required = false) String timestamp,
            @RequestHeader(value = "svix-signature", required = false) String signature,
            @RequestBody byte[] payload) {
        if (!verifier.isValid(id, timestamp, signature, payload)) {
            log.warn("Rejected Resend webhook with a missing or invalid signature");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid signature");
        }
        webhookService.process(id, payload);
        return ResponseEntity.ok("OK");
    }
}
