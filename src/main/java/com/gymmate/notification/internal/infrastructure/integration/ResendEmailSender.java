package com.gymmate.notification.internal.infrastructure.integration;

import com.gymmate.notification.internal.application.EmailLogo;
import com.gymmate.notification.internal.application.port.OutboundEmail;
import com.gymmate.notification.internal.application.port.PlatformEmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Platform email over Resend's HTTP API (https://resend.com/docs/api-reference/emails/send-email).
 * Off until {@code RESEND_API_KEY} is set.
 */
@Component
@Slf4j
public class ResendEmailSender implements PlatformEmailSender {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(1);

    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String from;
    private final RestClient restClient;

    public ResendEmailSender(
            ObjectMapper objectMapper,
            @Value("${app.email.resend.api-key:}") String apiKey,
            @Value("${app.email.resend.from:}") String from,
            @Value("${app.email.resend.base-url:https://api.resend.com}") String baseUrl) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey.trim();
        this.from = from.trim();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
        requestFactory.setReadTimeout(TIMEOUT);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    public boolean isConfigured() {
        return StringUtils.hasText(apiKey);
    }

    /** Retries once when Resend is rate-limiting or failing. The idempotency key keeps that to one email. */
    @Override
    public void send(OutboundEmail email) {
        // Serialised here because RestClient logs object bodies at DEBUG, and this one can hold an OTP.
        byte[] body = objectMapper.writeValueAsBytes(payload(email));
        String idempotencyKey = UUID.randomUUID().toString();

        Result result = post(body, idempotencyKey);
        if (result.isRetryable()) {
            log.warn("Resend answered {} for {}, retrying once", result.status(), email);
            pause();
            result = post(body, idempotencyKey);
        }
        if (!result.isAccepted()) {
            throw new ResendException("Resend rejected the email: HTTP " + result.status() + " " + describe(result.body()));
        }
    }

    private Result post(byte[] body, String idempotencyKey) {
        try {
            return restClient.post()
                    .uri("/emails")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .header(HttpHeaders.USER_AGENT, "gymmatehub-backend")
                    .header("Idempotency-Key", idempotencyKey)
                    .body(body)
                    .exchange((request, response) -> new Result(
                            response.getStatusCode().value(),
                            new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (RestClientException e) {
            throw new ResendException("Could not reach Resend", e);
        }
    }

    private Map<String, Object> payload(OutboundEmail email) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", StringUtils.hasText(from) ? from : email.from());
        payload.put("to", List.of(email.to()));
        payload.put("subject", email.subject());
        payload.put("html", email.html());
        payload.put("tags", List.of(Map.of("name", "type", "value", email.type().name().toLowerCase(Locale.ROOT))));
        if (!email.headers().isEmpty()) {
            payload.put("headers", email.headers());
        }
        if (EmailLogo.isReferencedBy(email.html())) {
            payload.put("attachments", List.of(Map.of(
                    "filename", EmailLogo.CONTENT_ID + ".png",
                    "content", Base64.getEncoder().encodeToString(logoBytes()),
                    "content_type", EmailLogo.CONTENT_TYPE,
                    "content_id", EmailLogo.CONTENT_ID)));
        }
        return payload;
    }

    private static byte[] logoBytes() {
        try {
            return EmailLogo.IMAGE.getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Resend's error name and message, e.g. "validation_error: The gymmatehub.com domain is not verified". */
    private String describe(String responseBody) {
        try {
            JsonNode error = objectMapper.readTree(responseBody);
            return error.path("name").asString("unknown_error") + ": " + error.path("message").asString("");
        } catch (JacksonException e) {
            return "(unreadable error body)";
        }
    }

    private static void pause() {
        try {
            Thread.sleep(RETRY_DELAY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResendException("Interrupted while waiting to retry", e);
        }
    }

    private record Result(int status, String body) {

        boolean isAccepted() {
            return status >= 200 && status < 300;
        }

        boolean isRetryable() {
            return status == 429 || status >= 500;
        }
    }
}
