package com.gymmate.unit.notification.integration;

import com.gymmate.notification.internal.application.EmailService;
import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.notification.internal.application.port.EmailType;
import com.gymmate.notification.internal.application.port.RealtimeNotifier;
import com.gymmate.notification.internal.application.port.SesConfigurationSetResolver;
import com.gymmate.notification.internal.application.port.SesTenantResolver;
import com.gymmate.notification.internal.infrastructure.integration.EmailChannelSender;
import com.gymmate.notification.internal.infrastructure.integration.ResendEmailSender;
import com.gymmate.notification.internal.infrastructure.integration.RoutingPlatformEmailSender;
import com.gymmate.notification.internal.infrastructure.integration.SmtpPlatformEmailSender;
import com.gymmate.whitelabel.api.WhitelabelApi;
import com.gymmate.whitelabel.api.dto.WhitelabelProfile;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** EmailService down to the wire: a local HTTP server stands in for Resend, a mock for SMTP. */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Resend email routing")
class ResendEmailRoutingTest {

    private static final String API_KEY = "re_test_secret";
    private static final String OTP = "483920";
    private static final String OTP_HTML = "<img src=\"cid:gymmatehub-logo\"><b>" + OTP + "</b>";

    private record Request(String path, String authorization, String idempotencyKey, JsonNode body) {
    }

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Deque<Integer> statuses = new ArrayDeque<>();
    private HttpServer server;

    private final TemplateEngine templateEngine = mock(TemplateEngine.class);
    private final RealtimeNotifier notifier = mock(RealtimeNotifier.class);
    private final WhitelabelApi whitelabelApi = mock(WhitelabelApi.class);
    private final EmailSuppressionService suppressionService = mock(EmailSuppressionService.class);
    private final JavaMailSender smtp = mock(JavaMailSender.class);

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(new Request(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    objectMapper.readTree(exchange.getRequestBody().readAllBytes())));
            int status = statuses.isEmpty() ? 200 : statuses.poll();
            byte[] answer = (status == 200 ? "{\"id\":\"1\"}"
                    : "{\"name\":\"some_error\",\"message\":\"went wrong\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();

        when(templateEngine.process(anyString(), any())).thenReturn(OTP_HTML);
        when(whitelabelApi.findProfile(any(), any())).thenReturn(Optional.empty());
        when(smtp.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private EmailService emailService(String apiKey) {
        return emailService(apiKey, Set.of(EmailType.OTP));
    }

    private EmailService emailService(String apiKey, Set<EmailType> resendRoutes) {
        ResendEmailSender resend = new ResendEmailSender(objectMapper, apiKey,
                "GymMateHub <hello@gymmatehub.test>", "http://localhost:" + server.getAddress().getPort());
        SmtpPlatformEmailSender smtpSender = new SmtpPlatformEmailSender(
                smtp, mock(SesTenantResolver.class), mock(SesConfigurationSetResolver.class));
        EmailService service = new EmailService(templateEngine, notifier, whitelabelApi, suppressionService,
                new RoutingPlatformEmailSender(resend, smtpSender, resendRoutes), null);
        ReflectionTestUtils.setField(service, "defaultFromEmail", "noreply@gymmatehub.test");
        return service;
    }

    private JavaMailSender tenantSmtp() {
        WhitelabelProfile profile = mock(WhitelabelProfile.class);
        when(profile.smtpEnabled()).thenReturn(true);
        when(profile.smtpFromEmail()).thenReturn("team@gym.test");
        JavaMailSender tenantSmtp = mock(JavaMailSender.class);
        when(tenantSmtp.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
        when(whitelabelApi.findProfile(any(), any())).thenReturn(Optional.of(profile));
        when(whitelabelApi.findTenantMailSender(any(), any())).thenReturn(Optional.of(tenantSmtp));
        return tenantSmtp;
    }

    private void sendOtp(EmailService service) {
        service.sendOtpEmail("ada@example.com", "Ada", OTP, 5, "user-1");
    }

    @Test
    @DisplayName("sends the OTP through Resend, with the logo inline")
    void otpGoesThroughResend() throws Exception {
        sendOtp(emailService(API_KEY));

        assertThat(requests).hasSize(1);
        Request request = requests.getFirst();
        assertThat(request.path()).isEqualTo("POST /emails");
        assertThat(request.authorization()).isEqualTo("Bearer " + API_KEY);
        assertThat(request.idempotencyKey()).isNotBlank();
        JsonNode body = request.body();
        assertThat(body.path("from").asString()).isEqualTo("GymMateHub <hello@gymmatehub.test>");
        assertThat(body.path("to").path(0).asString()).isEqualTo("ada@example.com");
        assertThat(body.path("subject").asString()).isEqualTo("Your Verification Code");
        assertThat(body.path("html").asString()).isEqualTo(OTP_HTML);
        assertThat(body.path("tags").path(0).path("value").asString()).isEqualTo("otp");
        JsonNode logo = body.path("attachments").path(0);
        assertThat(logo.path("content_id").asString()).isEqualTo("gymmatehub-logo");
        assertThat(Base64.getDecoder().decode(logo.path("content").asString())).startsWith(0x89, 'P', 'N', 'G');

        verify(smtp, never()).send(any(MimeMessage.class));
        verify(notifier).sendEmailStatus(eq("user-1"), eq("SENT"), anyString());
    }

    @Test
    @DisplayName("keeps types that aren't routed to Resend on SMTP")
    void otherTypesStayOnSmtp() {
        emailService(API_KEY).sendHtmlEmail("ada@example.com", "Invite", "<p>Hi</p>");

        assertThat(requests).isEmpty();
        verify(smtp).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("sends everything over SMTP without an API key")
    void noKeyMeansSmtp() {
        sendOtp(emailService(""));

        assertThat(requests).isEmpty();
        verify(smtp).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("a tenant's own SMTP wins over Resend")
    void tenantSmtpWins() {
        JavaMailSender tenantSmtp = tenantSmtp();

        sendOtp(emailService(API_KEY));

        verify(tenantSmtp).send(any(MimeMessage.class));
        assertThat(requests).isEmpty();
        verify(smtp, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("retries a rate limit once, with the same idempotency key")
    void retriesOnce() {
        statuses.add(429);

        sendOtp(emailService(API_KEY));

        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).idempotencyKey()).isEqualTo(requests.get(1).idempotencyKey());
        verify(smtp, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("falls back to SMTP when Resend rejects the email, without logging the code or the key")
    void fallsBackToSmtp(CapturedOutput output) {
        statuses.add(403);

        sendOtp(emailService(API_KEY));

        assertThat(requests).hasSize(1);
        verify(smtp).send(any(MimeMessage.class));
        verify(notifier).sendEmailStatus(eq("user-1"), eq("SENT"), anyString());
        assertThat(output.getAll())
                .contains("some_error: went wrong")
                .doesNotContain(OTP)
                .doesNotContain(API_KEY);
    }

    @Test
    @DisplayName("falls back to SMTP when Resend can't be reached")
    void fallsBackWhenUnreachable() {
        EmailService service = emailService(API_KEY);
        server.stop(0);

        sendOtp(service);

        verify(smtp).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("reports FAILED when neither provider accepts the OTP")
    void bothFail() {
        statuses.add(403);
        doThrow(new MailSendException("smtp down")).when(smtp).send(any(MimeMessage.class));

        sendOtp(emailService(API_KEY));

        verify(notifier).sendEmailStatus(eq("user-1"), eq("FAILED"), anyString());
    }

    @Test
    @DisplayName("sends billing emails from the platform, even for a tenant with its own SMTP")
    void billingIgnoresTenantSmtp() {
        JavaMailSender tenantSmtp = tenantSmtp();

        emailService(API_KEY, Set.of(EmailType.BILLING)).sendBillingEmail("owner@gym.test", "Receipt", "<p>Paid</p>");

        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().body().path("tags").path(0).path("value").asString()).isEqualTo("billing");
        verify(tenantSmtp, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("skips billing emails to suppressed addresses")
    void billingRespectsSuppression() {
        when(suppressionService.isSuppressed("owner@gym.test")).thenReturn(true);

        emailService(API_KEY, Set.of(EmailType.BILLING)).sendBillingEmail("owner@gym.test", "Receipt", "<p>Paid</p>");

        assertThat(requests).isEmpty();
        verify(smtp, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("treats broadcasts as marketing, apart from other pre-rendered emails")
    void broadcastsAreMarketing() throws Exception {
        EmailService service = emailService(API_KEY, Set.of(EmailType.GENERAL));

        new EmailChannelSender(service).send("ada@example.com", "News", "<p>Hi</p>");
        assertThat(requests).isEmpty();
        verify(smtp).send(any(MimeMessage.class));

        service.sendHtmlEmail("ada@example.com", "Invite", "<p>Join</p>");
        assertThat(requests).hasSize(1);
    }

    @Test
    @DisplayName("reports FAILED, not SENT, when the address is suppressed")
    void suppressedOtpIsReported() {
        when(suppressionService.isSuppressed("ada@example.com")).thenReturn(true);

        sendOtp(emailService(API_KEY));

        assertThat(requests).isEmpty();
        verify(notifier).sendEmailStatus(eq("user-1"), eq("FAILED"), anyString());
        verify(notifier, never()).sendEmailStatus(anyString(), eq("SENT"), anyString());
    }
}
