package com.gymmate.notification.internal.application;

import com.gymmate.notification.internal.application.port.SnsProcessedMessageRepository;
import com.gymmate.notification.internal.domain.SnsProcessedMessage;
import com.gymmate.notification.internal.domain.SuppressionReason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Feeds Resend's bounce and complaint events into the suppression list, as {@link SesWebhookService}
 * does for SES. Failures propagate, so that Resend delivers the event again.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ResendWebhookService {

    /** Marks Resend's rows in the processed-message table, which is shared with SNS. */
    private static final String SOURCE = "resend";

    private final ObjectMapper objectMapper;
    private final SnsProcessedMessageRepository processedMessageRepository;
    private final EmailSuppressionService suppressionService;

    /** @param messageId the svix-id header, the same on every delivery attempt of one event */
    @Transactional
    public void process(String messageId, byte[] payload) {
        if (processedMessageRepository.existsByMessageId(messageId)) {
            log.debug("Skipping already processed Resend event: {}", messageId);
            return;
        }

        JsonNode event = objectMapper.readTree(payload);
        String type = event.path("type").asString("unknown");
        JsonNode data = event.path("data");
        switch (type) {
            case "email.bounced" -> handleBounce(data);
            case "email.complained" -> handleComplaint(data);
            default -> {
                log.debug("Ignoring Resend event type: {}", type);
                return;
            }
        }

        processedMessageRepository.save(SnsProcessedMessage.builder()
                .messageId(messageId)
                .topicArn(SOURCE)
                .messageType("Webhook")
                .eventType(type)
                .build());
    }

    private void handleBounce(JsonNode data) {
        JsonNode bounce = data.path("bounce");
        String bounceType = bounce.path("type").asString("Undetermined");
        String subType = bounce.path("subType").asString("Undetermined");
        String diagnostic = diagnostic(bounce);

        for (String email : recipients(data)) {
            if ("Permanent".equalsIgnoreCase(bounceType)) {
                suppressionService.suppressPermanent(email, SuppressionReason.PERMANENT_BOUNCE, bounceType, subType,
                        diagnostic, null, null);
            } else {
                suppressionService.recordTransientBounce(email, subType, diagnostic, null, null);
            }
        }
    }

    private void handleComplaint(JsonNode data) {
        for (String email : recipients(data)) {
            suppressionService.suppressPermanent(email, SuppressionReason.COMPLAINT, "Complaint", "abuse",
                    "Marked as spam (reported by Resend)", null, null);
        }
    }

    private static List<String> recipients(JsonNode data) {
        List<String> recipients = new ArrayList<>();
        data.path("to").forEach(to -> recipients.add(to.asString("")));
        return recipients;
    }

    /** The receiving server's own words when Resend passes them on, otherwise Resend's explanation. */
    private static String diagnostic(JsonNode bounce) {
        List<String> codes = new ArrayList<>();
        bounce.path("diagnosticCode").forEach(code -> codes.add(code.asString("")));
        return codes.isEmpty() ? bounce.path("message").asString(null) : String.join("; ", codes);
    }
}
