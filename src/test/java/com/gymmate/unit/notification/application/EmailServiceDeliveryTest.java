package com.gymmate.unit.notification.application;

import com.gymmate.notification.internal.application.EmailService;
import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.notification.internal.application.port.ChannelException;
import com.gymmate.notification.internal.application.port.RealtimeNotifier;
import com.gymmate.notification.internal.application.port.SesConfigurationSetResolver;
import com.gymmate.notification.internal.application.port.SesTenantResolver;
import com.gymmate.notification.internal.infrastructure.integration.EmailChannelSender;
import com.gymmate.shared.multitenancy.TenantScope;
import com.gymmate.whitelabel.api.WhitelabelApi;
import com.gymmate.whitelabel.api.dto.WhitelabelProfile;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("EmailService SMTP Delivery Routing Tests")
class EmailServiceDeliveryTest {

    @Mock
    private TemplateEngine templateEngine;
    @Mock
    private RealtimeNotifier realtimeNotifier;
    @Mock
    private WhitelabelApi whitelabelApi;
    @Mock
    private EmailSuppressionService suppressionService;
    @Mock
    private SesTenantResolver sesTenantResolver;
    @Mock
    private SesConfigurationSetResolver sesConfigurationSetResolver;
    @Mock
    private JavaMailSender defaultMailSender;

    private EmailService emailService;

    @BeforeEach
    void setUp() {
        emailService = new EmailService(
                templateEngine,
                realtimeNotifier,
                whitelabelApi,
                suppressionService,
                sesTenantResolver,
                sesConfigurationSetResolver,
                defaultMailSender);
        ReflectionTestUtils.setField(emailService, "defaultFromEmail", "noreply@gymmatehub.com");
        ReflectionTestUtils.setField(emailService, "defaultFromName", "GymMateHub");
        ReflectionTestUtils.setField(emailService, "defaultMailHost", "live.smtp.mailtrap.io");

        lenient().when(whitelabelApi.findProfile(any(), any())).thenReturn(Optional.empty());
        lenient().when(suppressionService.isSuppressed(any())).thenReturn(false);
    }

    @Test
    @DisplayName("sends platform marketing email via default SMTP with formatted From, CRLF-stripped subject, and unsubscribe headers")
    void sendMarketingHtmlEmail_usesDefaultSmtpWithoutSesHeaders() throws Exception {
        when(defaultMailSender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));

        emailService.sendMarketingHtmlEmail(
                "member@example.com",
                "Monthly\r\nUpdate",
                "<img src=\"cid:gymmatehub-logo\"><p>News</p>",
                "https://app.gymmatehub.com/unsubscribe?token=abc");

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(defaultMailSender).send(captor.capture());

        MimeMessage sent = captor.getValue();
        assertThat(sent.getFrom()[0].toString()).contains("GymMateHub").contains("noreply@gymmatehub.com");
        assertThat(sent.getSubject()).isEqualTo("MonthlyUpdate");
        assertThat(sent.getHeader("List-Unsubscribe", null))
                .contains("<https://app.gymmatehub.com/unsubscribe?token=abc>");
        assertThat(sent.getHeader("List-Unsubscribe-Post", null)).isEqualTo("List-Unsubscribe=One-Click");
        assertThat(sent.getHeader("X-SES-TENANT", null)).isNull();
        verifyNoInteractions(sesTenantResolver, sesConfigurationSetResolver);
    }

    @Test
    @DisplayName("prefers tenant whitelabel SMTP over platform default SMTP")
    void sendHtmlEmail_usesTenantWhitelabelSmtpWhenEnabled() {
        UUID orgId = UUID.randomUUID();
        UUID gymId = UUID.randomUUID();
        JavaMailSender tenantSender = mock(JavaMailSender.class);
        when(tenantSender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
        when(whitelabelApi.findProfile(orgId, gymId)).thenReturn(Optional.of(new WhitelabelProfile(
                "Iron Gym", null, null, null, null, null, null,
                true, "custom@irongym.com", "Iron Gym", "smtp@irongym.com", false)));
        when(whitelabelApi.findTenantMailSender(orgId, gymId)).thenReturn(Optional.of(tenantSender));

        try (TenantScope ignored = TenantScope.activate(orgId, gymId)) {
            emailService.sendHtmlEmail("member@example.com", "Class Update", "<p>Booked!</p>");
        }

        verify(tenantSender).send(any(MimeMessage.class));
        verifyNoInteractions(defaultMailSender);
    }

    @Test
    @DisplayName("attaches X-SES headers only when sending via AWS SES SMTP")
    void sendHtmlEmail_attachesSesHeadersOnlyForAwsSesHost() throws Exception {
        when(defaultMailSender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
        when(sesTenantResolver.resolveTenant(any(), any())).thenReturn("gymmatehub");
        when(sesConfigurationSetResolver.resolveConfigurationSet(any(), any())).thenReturn("gymmatehub-prod");

        ReflectionTestUtils.setField(emailService, "defaultMailHost", "email-smtp.us-east-2.amazonaws.com");
        emailService.sendHtmlEmail("a@example.com", "SES Test", "<p>Hi</p>");

        ArgumentCaptor<MimeMessage> sesCaptor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(defaultMailSender).send(sesCaptor.capture());
        assertThat(sesCaptor.getValue().getHeader("X-SES-TENANT", null)).isEqualTo("gymmatehub");
        assertThat(sesCaptor.getValue().getHeader("X-SES-CONFIGURATION-SET", null)).isEqualTo("gymmatehub-prod");
    }

    @Test
    @DisplayName("skips suppressed recipients without invoking SMTP")
    void sendHtmlEmail_skipsSuppressedRecipient() {
        when(suppressionService.isSuppressed("bounced@example.com")).thenReturn(true);

        emailService.sendHtmlEmail("bounced@example.com", "Notice", "<p>Hi</p>");

        verifyNoInteractions(defaultMailSender);
    }

    @Test
    @DisplayName("EmailChannelSender propagates synchronous delivery failures as ChannelException")
    void emailChannelSender_surfacesDeliveryFailures() {
        when(defaultMailSender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
        doThrow(new MailSendException("SMTP down")).when(defaultMailSender).send(any(MimeMessage.class));

        EmailChannelSender sender = new EmailChannelSender(emailService);

        assertThatThrownBy(() -> sender.send("a@example.com", "Campaign", "<p>Hi</p>"))
                .isInstanceOf(ChannelException.class)
                .hasMessageContaining("Failed to send email");
    }

    @Test
    @DisplayName("isUndeliverable delegates to suppressionService and sendOtpEmail emits FAILED when suppressed")
    void sendOtpEmail_emitsFailedWhenSuppressed() {
        when(suppressionService.isSuppressed("blocked@example.com")).thenReturn(true);
        when(templateEngine.process(any(String.class), any())).thenReturn("<p>OTP</p>");

        assertThat(emailService.isUndeliverable("blocked@example.com")).isTrue();
        emailService.sendOtpEmail("blocked@example.com", "Ada", "123456", 5, "user-1");

        verify(realtimeNotifier).sendEmailStatus("user-1", "SENDING", "Sending verification email...");
        verify(realtimeNotifier).sendEmailStatus("user-1", "FAILED", "We can't deliver email to this address.");
        verifyNoInteractions(defaultMailSender);
    }
}
