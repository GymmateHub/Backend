package com.gymmate.notification.internal.application;

import com.gymmate.notification.internal.application.port.InboundMessageVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.gymmate.notification.internal.domain.SnsProcessedMessage;
import com.gymmate.notification.internal.domain.SuppressionReason;
import com.gymmate.notification.internal.application.port.SnsProcessedMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Service processing incoming Amazon SNS webhooks for SES event delivery.
 * Handles subscription handshake confirmation, cryptographic verification,
 * deduplication, and suppression list updates for bounces/complaints.
 */
@Service
@Slf4j
public class SesWebhookService {

    private static final Pattern SNS_SUBSCRIBE_URL_PATTERN =
            Pattern.compile("^https://sns\\.[a-z0-9\\-]+\\.amazonaws\\.com/.*$");

    private final ObjectMapper objectMapper;
    private final InboundMessageVerifier signatureVerifier;
    private final SnsProcessedMessageRepository processedMessageRepository;
    private final EmailSuppressionService suppressionService;
    private final Set<String> allowedTopicArns;

    @Autowired
    public SesWebhookService(
            ObjectMapper objectMapper,
            InboundMessageVerifier signatureVerifier,
            SnsProcessedMessageRepository processedMessageRepository,
            EmailSuppressionService suppressionService,
            @Value("${app.aws.sns.allowed-topic-arns:}") String allowedTopicArnsCsv) {
        this.objectMapper = objectMapper;
        this.signatureVerifier = signatureVerifier;
        this.processedMessageRepository = processedMessageRepository;
        this.suppressionService = suppressionService;
        this.allowedTopicArns = allowedTopicArnsCsv == null || allowedTopicArnsCsv.isBlank()
                ? Set.of()
                : Arrays.stream(allowedTopicArnsCsv.split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
    }

    public SesWebhookService(
            ObjectMapper objectMapper,
            InboundMessageVerifier signatureVerifier,
            SnsProcessedMessageRepository processedMessageRepository,
            EmailSuppressionService suppressionService) {
        this(objectMapper, signatureVerifier, processedMessageRepository, suppressionService, "");
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /**
     * Process raw SNS JSON payload.
     */
    public void processSnsPayload(String rawPayload) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            String messageType = root.path("Type").asString("");

            if ("SubscriptionConfirmation".equalsIgnoreCase(messageType)) {
                handleSubscriptionConfirmation(root);
                return;
            }

            if ("Notification".equalsIgnoreCase(messageType)) {
                handleNotification(root);
                return;
            }

            if ("UnsubscribeConfirmation".equalsIgnoreCase(messageType)) {
                log.info("Received SNS UnsubscribeConfirmation");
                return;
            }

            log.warn("Unrecognised SNS message type: {}", messageType);
        } catch (Exception e) {
            log.error("Error processing SNS payload: {}", e.getMessage(), e);
        }
    }

    /**
     * Handle the SNS Subscription confirmation handshake by executing a GET on SubscribeURL.
     */
    private void handleSubscriptionConfirmation(JsonNode root) {
        String subscribeUrl = root.path("SubscribeURL").asString(null);
        String topicArn = root.path("TopicArn").asString("");
        log.info("Received SNS SubscriptionConfirmation for topic: {}", topicArn);

        if (!isTopicAllowed(topicArn)) {
            log.error("Rejected SNS SubscriptionConfirmation from untrusted TopicArn: {}", topicArn);
            return;
        }

        if (subscribeUrl == null || !SNS_SUBSCRIBE_URL_PATTERN.matcher(subscribeUrl).matches()) {
            log.error("Rejected invalid SubscribeURL in SubscriptionConfirmation payload");
            return;
        }

        // Verify signature before executing GET
        if (!signatureVerifier.verifySignature(root)) {
            log.error("SNS signature verification failed for SubscriptionConfirmation");
            return;
        }

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(subscribeUrl))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("Successfully confirmed SNS subscription for topic {}. Status: {}", topicArn, response.statusCode());
            } else {
                log.error("Failed to confirm SNS subscription for topic {}. HTTP status: {}", topicArn, response.statusCode());
            }
        } catch (Exception e) {
            log.error("Exception occurred while confirming SNS subscription: {}", e.getMessage(), e);
        }
    }

    /**
     * Handle a notification message from SNS containing SES event data.
     */
    @Transactional
    public void handleNotification(JsonNode root) {
        String messageId = root.path("MessageId").asString(null);
        String topicArn = root.path("TopicArn").asString("");

        if (messageId == null || messageId.isBlank()) {
            log.error("SNS Notification missing MessageId");
            return;
        }

        // 1. Validate TopicArn allowlist (fail closed when unconfigured or mismatched)
        if (!isTopicAllowed(topicArn)) {
            log.error("Rejected SNS Notification from untrusted TopicArn: {}", topicArn);
            return;
        }

        // 2. Verify signature before idempotency DB check or payload parsing
        if (!signatureVerifier.verifySignature(root)) {
            log.error("Signature verification failed for SNS messageId: {}", messageId);
            return;
        }

        // 3. Check idempotency
        if (processedMessageRepository.existsByMessageId(messageId)) {
            log.debug("Skipping already processed SNS message: {}", messageId);
            return;
        }

        // 3. Parse SES Event from Message content
        String messageContent = root.path("Message").asString("");
        String eventType = "UNKNOWN";

        try {
            JsonNode sesEvent = objectMapper.readTree(messageContent);
            eventType = resolveEventType(sesEvent);

            processSesEvent(eventType, sesEvent);

            // 4. Save processed record for idempotency
            SnsProcessedMessage processedRecord = SnsProcessedMessage.builder()
                    .messageId(messageId)
                    .topicArn(topicArn)
                    .messageType("Notification")
                    .eventType(eventType)
                    .build();
            processedMessageRepository.save(processedRecord);

            log.info("Successfully processed SNS SES event [{}] for messageId: {}", eventType, messageId);
        } catch (Exception e) {
            log.error("Error parsing/processing SES event JSON inside SNS message {}: {}", messageId, e.getMessage(), e);
        }
    }

    private boolean isTopicAllowed(String topicArn) {
        return topicArn != null && !topicArn.isBlank() && allowedTopicArns.contains(topicArn);
    }

    private String resolveEventType(JsonNode sesEvent) {
        if (sesEvent.hasNonNull("eventType")) {
            return sesEvent.path("eventType").asString();
        }
        if (sesEvent.hasNonNull("notificationType")) {
            return sesEvent.path("notificationType").asString();
        }
        return "UNKNOWN";
    }

    private void processSesEvent(String eventType, JsonNode sesEvent) {
        switch (eventType.toUpperCase()) {
            case "BOUNCE" -> handleBounce(sesEvent);
            case "COMPLAINT" -> handleComplaint(sesEvent);
            case "DELIVERY" -> handleDelivery(sesEvent);
            case "REJECT" -> handleReject(sesEvent);
            case "RENDERING FAILURE", "RENDERING_FAILURE" -> handleRenderingFailure(sesEvent);
            default -> log.debug("Received SES event type: {}", eventType);
        }
    }

    private void handleBounce(JsonNode sesEvent) {
        JsonNode bounceNode = sesEvent.path("bounce");
        String bounceType = bounceNode.path("bounceType").asString("Permanent");
        String bounceSubType = bounceNode.path("bounceSubType").asString("General");

        JsonNode recipients = bounceNode.path("bouncedRecipients");
        if (recipients.isArray()) {
            for (JsonNode recipient : recipients) {
                String email = recipient.path("emailAddress").asString();
                String diagnostic = recipient.path("diagnosticCode").asString(null);

                if ("Permanent".equalsIgnoreCase(bounceType)) {
                    suppressionService.suppressPermanent(email, SuppressionReason.PERMANENT_BOUNCE, bounceType, bounceSubType, diagnostic, null, null);
                    log.error("SES Hard Bounce: Suppressed {} (subType: {}, diagnostic: {})", email, bounceSubType, diagnostic);
                } else {
                    suppressionService.recordTransientBounce(email, bounceSubType, diagnostic, null, null);
                    log.warn("SES Transient Bounce: Recorded soft bounce for {} (subType: {})", email, bounceSubType);
                }
            }
        }
    }

    private void handleComplaint(JsonNode sesEvent) {
        JsonNode complaintNode = sesEvent.path("complaint");
        String feedbackType = complaintNode.path("complaintFeedbackType").asString("abuse");

        JsonNode recipients = complaintNode.path("complainedRecipients");
        if (recipients.isArray()) {
            for (JsonNode recipient : recipients) {
                String email = recipient.path("emailAddress").asString();
                suppressionService.suppressPermanent(email, SuppressionReason.COMPLAINT, "Complaint", feedbackType, "FeedbackType: " + feedbackType, null, null);
                log.error("SES Spam Complaint: Permanently suppressed {} (feedback: {})", email, feedbackType);
            }
        }
    }

    private void handleDelivery(JsonNode sesEvent) {
        JsonNode mail = sesEvent.path("mail");
        String messageId = mail.path("messageId").asString();
        log.debug("SES Delivery confirmed for messageId: {}", messageId);
    }

    private void handleReject(JsonNode sesEvent) {
        JsonNode mail = sesEvent.path("mail");
        String reason = sesEvent.path("reject").path("reason").asString("Unknown");
        log.error("SES Pre-send Reject for messageId: {}. Reason: {}", mail.path("messageId").asString(), reason);
    }

    private void handleRenderingFailure(JsonNode sesEvent) {
        JsonNode failure = sesEvent.path("failure");
        String errorMessage = failure.path("errorMessage").asString();
        String templateName = failure.path("templateName").asString();
        log.error("SES Rendering Failure for template: {}. Error: {}", templateName, errorMessage);
    }
}
