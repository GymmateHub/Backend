package com.gymmate.unit.notification.application;

import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.notification.internal.application.SesWebhookService;
import com.gymmate.notification.internal.application.UnsubscribeTokenService;
import com.gymmate.notification.internal.domain.SuppressionReason;
import com.gymmate.notification.internal.infrastructure.web.SesWebhookController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("SesWebhookController Unit Tests")
class SesWebhookControllerTest {

    @Mock
    private SesWebhookService sesWebhookService;

    @Mock
    private EmailSuppressionService suppressionService;

    private UnsubscribeTokenService unsubscribeTokenService;
    private SesWebhookController controller;

    @BeforeEach
    void setUp() {
        unsubscribeTokenService = new UnsubscribeTokenService("test-unsubscribe-secret-at-least-32-bytes!");
        controller = new SesWebhookController(sesWebhookService, suppressionService, unsubscribeTokenService);
    }

    @Test
    @DisplayName("Should return 200 OK for SES event webhook")
    void shouldHandleSesEventWebhook() {
        String payload = "{\"Type\":\"Notification\"}";
        ResponseEntity<String> response = controller.handleSesEvent(payload);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("OK");
        verify(sesWebhookService).processSnsPayload(payload);
    }

    @Test
    @DisplayName("Should process verified one-click unsubscribe and suppress email")
    void shouldHandleOneClickUnsubscribe() {
        String token = unsubscribeTokenService.generateToken("unsub@example.com");
        ResponseEntity<String> response = controller.handleOneClickUnsubscribe("unsub@example.com", token);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        verify(suppressionService).suppressPermanent(
                eq("unsub@example.com"),
                eq(SuppressionReason.UNSUBSCRIBED),
                eq("Unsubscribed"),
                eq("OneClick"),
                anyString(),
                eq(null),
                eq(null));
    }

    @Test
    @DisplayName("Should reject one-click unsubscribe when token is invalid or missing")
    void shouldRejectInvalidUnsubscribeToken() {
        ResponseEntity<String> response = controller.handleOneClickUnsubscribe("victim@example.com", "forged");

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        verifyNoInteractions(suppressionService);
    }

    @Test
    @DisplayName("Should reject web unsubscribe when token is missing or invalid")
    void shouldRejectInvalidWebUnsubscribe() {
        ResponseEntity<String> response = controller.handleWebUnsubscribe("victim@example.com", null);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        verifyNoInteractions(suppressionService);
    }
}
