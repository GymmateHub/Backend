package com.gymmate.notification;

import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Resend's signed events, through the real security chain into the suppression list. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.email.resend.webhook-secret=whsec_plJ3nmyCDGBKInavdOK15jsl")
@DisplayName("Resend webhook")
class ResendWebhookIntegrationTest extends PostgresIntegrationTest {

    private static final byte[] KEY = Base64.getDecoder().decode("plJ3nmyCDGBKInavdOK15jsl");

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailSuppressionService suppressionService;

    private final String recipient = "user-" + UUID.randomUUID() + "@example.com";

    @Test
    @DisplayName("a permanent bounce suppresses the address")
    void permanentBounce() throws Exception {
        deliver(eventId(), bounce("Permanent", "General"));

        assertThat(suppressionService.isSuppressed(recipient)).isTrue();
        assertThat(column("reason")).isEqualTo("PERMANENT_BOUNCE");
        assertThat(column("diagnostic_code")).isEqualTo("smtp; 550 5.1.1 no such user");
    }

    @Test
    @DisplayName("a complaint suppresses the address")
    void complaint() throws Exception {
        deliver(eventId(), """
                {"type":"email.complained","data":{"to":["%s"]}}""".formatted(recipient));

        assertThat(suppressionService.isSuppressed(recipient)).isTrue();
        assertThat(column("reason")).isEqualTo("COMPLAINT");
    }

    @Test
    @DisplayName("three different transient bounces suppress; one event delivered three times doesn't")
    void transientBounces() throws Exception {
        String event = bounce("Transient", "MailboxFull");
        String id = eventId();
        deliver(id, event);
        deliver(id, event);
        deliver(id, event);
        assertThat(suppressionService.isSuppressed(recipient)).isFalse();

        deliver(eventId(), event);
        deliver(eventId(), event);
        assertThat(suppressionService.isSuppressed(recipient)).isTrue();
    }

    @Test
    @DisplayName("other events are accepted and ignored")
    void otherEvents() throws Exception {
        deliver(eventId(), """
                {"type":"email.delivered","data":{"to":["%s"]}}""".formatted(recipient));

        assertThat(suppressionService.isSuppressed(recipient)).isFalse();
    }

    @Test
    @DisplayName("unsigned and forged requests are rejected")
    void rejectsForgeries() throws Exception {
        String event = bounce("Permanent", "General");
        mockMvc.perform(post("/api/webhooks/resend/events").contentType(MediaType.APPLICATION_JSON).content(event))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/webhooks/resend/events").contentType(MediaType.APPLICATION_JSON).content(event)
                        .header("svix-id", eventId())
                        .header("svix-timestamp", Long.toString(Instant.now().getEpochSecond()))
                        .header("svix-signature", "v1,Zm9yZ2Vk"))
                .andExpect(status().isUnauthorized());

        assertThat(suppressionService.isSuppressed(recipient)).isFalse();
    }

    private void deliver(String id, String event) throws Exception {
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        String signature = Base64.getEncoder().encodeToString(
                mac.doFinal((id + "." + timestamp + "." + event).getBytes(StandardCharsets.UTF_8)));
        mockMvc.perform(post("/api/webhooks/resend/events").contentType(MediaType.APPLICATION_JSON).content(event)
                        .header("svix-id", id)
                        .header("svix-timestamp", timestamp)
                        .header("svix-signature", "v1," + signature))
                .andExpect(status().isOk());
    }

    private String bounce(String type, String subType) {
        return """
                {"type":"email.bounced","data":{"to":["%s"],"bounce":{"type":"%s","subType":"%s",
                "message":"It bounced","diagnosticCode":["smtp; 550 5.1.1 no such user"]}}}"""
                .formatted(recipient, type, subType);
    }

    private static String eventId() {
        return "msg_" + UUID.randomUUID();
    }

    private String column(String name) {
        return jdbc.queryForObject("SELECT " + name + " FROM email_suppressions WHERE email = ?", String.class, recipient);
    }
}
