package com.gymmate.notification.internal.application;

import com.gymmate.configuration.api.MessageTemplateConfigApi;
import com.gymmate.configuration.api.dto.RenderedEmail;
import com.gymmate.notification.api.EmailApi;
import com.gymmate.notification.internal.application.port.EmailType;
import com.gymmate.notification.internal.application.port.OutboundEmail;
import com.gymmate.notification.internal.application.port.PlatformEmailSender;
import com.gymmate.notification.internal.application.port.RealtimeNotifier;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.whitelabel.api.WhitelabelApi;
import com.gymmate.whitelabel.api.dto.WhitelabelProfile;

import jakarta.mail.MessagingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@Slf4j
public class EmailService implements EmailApi {

    private final TemplateEngine templateEngine;
    private final RealtimeNotifier sseEmitterRegistry;
    private final WhitelabelApi whitelabelApi;
    private final EmailSuppressionService suppressionService;
    // Used whenever the tenant has no whitelabel SMTP configured/enabled, e.g. every
    // /api/auth/** request, where TenantContext is never populated (see
    // TenantFilter.NON_TENANT_ENDPOINTS), so a whitelabel lookup is guaranteed to come
    // back empty. BUG-001.
    private final PlatformEmailSender platformEmailSender;
    private final MessageTemplateConfigApi messageTemplateConfigApi;

    public EmailService(
            TemplateEngine templateEngine,
            RealtimeNotifier sseEmitterRegistry,
            WhitelabelApi whitelabelApi,
            EmailSuppressionService suppressionService,
            PlatformEmailSender platformEmailSender,
            MessageTemplateConfigApi messageTemplateConfigApi) {
        this.templateEngine = templateEngine;
        this.sseEmitterRegistry = sseEmitterRegistry;
        this.whitelabelApi = whitelabelApi;
        this.suppressionService = suppressionService;
        this.platformEmailSender = platformEmailSender;
        this.messageTemplateConfigApi = messageTemplateConfigApi;
    }

    @Value("${spring.mail.from:noreply@gymmatehub.com}")
    private String defaultFromEmail;

    @Async
    @Override
    public void sendPasswordResetEmail(String to, String name, String resetLink) {
        try {
            Context context = new Context();
            context.setVariable("name", name);
            context.setVariable("resetLink", resetLink);

            RenderedEmail configured = resolveTemplate(
                    "EMAIL_PASSWORD_RESET",
                    Map.of("name", name != null ? name : "", "resetLink", resetLink != null ? resetLink : ""));
            if (configured != null && !configured.enabled()) {
                log.info("Skipping disabled email template EMAIL_PASSWORD_RESET for recipient: {}", to);
                return;
            }

            String subject = configured != null && StringUtils.hasText(configured.subject())
                    ? configured.subject()
                    : "Reset Your Password";
            String emailContent = configured != null && configured.bodyCustomised() && StringUtils.hasText(configured.htmlBody())
                    ? configured.htmlBody()
                    : templateEngine.process("password-reset", context);
            sendEmailInternal(EmailType.PASSWORD_RESET, to, subject, emailContent);
            log.info("Password reset email sent to: {}", to);
        } catch (MessagingException e) {
            log.error("Failed to send password reset email to: {}", to, e);
            throw new RuntimeException("Failed to send password reset email", e);
        }
    }

    @Override
    public boolean isUndeliverable(String email) {
        return suppressionService.isSuppressed(email);
    }

    @Async
    @Override
    public void sendOtpEmail(String to, String firstName, String otp, int validityMinutes, String userId) {
        sseEmitterRegistry.sendEmailStatus(userId, "SENDING", "Sending verification email...");

        try {
            log.info("Attempting to send OTP email for userId: {}", userId);

            Context context = new Context();
            context.setVariable("firstName", firstName);
            context.setVariable("otp", otp);
            context.setVariable("validityMinutes", validityMinutes);

            RenderedEmail configured = resolveTemplate(
                    "EMAIL_REGISTRATION_OTP",
                    Map.of(
                            "firstName", firstName != null ? firstName : "",
                            "otp", otp != null ? otp : "",
                            "validityMinutes", validityMinutes));
            if (configured != null && !configured.enabled()) {
                log.info("Skipping disabled email template EMAIL_REGISTRATION_OTP for recipient: {}", to);
                return;
            }

            String subject = configured != null && StringUtils.hasText(configured.subject())
                    ? configured.subject()
                    : "Your Verification Code";
            String emailContent = configured != null && configured.bodyCustomised() && StringUtils.hasText(configured.htmlBody())
                    ? configured.htmlBody()
                    : templateEngine.process("registration-otp", context);
            if (!sendEmailInternal(EmailType.OTP, to, subject, emailContent)) {
                sseEmitterRegistry.sendEmailStatus(userId, "FAILED", "We can't deliver email to this address.");
                return;
            }
            log.info("OTP email sent successfully to: {}", to);

            sseEmitterRegistry.sendEmailStatus(userId, "SENT", "Verification email sent successfully");

        } catch (Exception e) {
            log.error("Failed to send OTP email to: {}", to, e);
            sseEmitterRegistry.sendEmailStatus(userId, "FAILED",
                    "Failed to send verification email. Please try resending.");
        }
    }

    @Async
    @Override
    public void sendWelcomeEmail(String to, String firstName) {
        try {
            Context context = new Context();
            context.setVariable("firstName", firstName);

            RenderedEmail configured = resolveTemplate(
                    "EMAIL_WELCOME",
                    Map.of("firstName", firstName != null ? firstName : ""));
            if (configured != null && !configured.enabled()) {
                log.info("Skipping disabled email template EMAIL_WELCOME for recipient: {}", to);
                return;
            }

            String subject = configured != null && StringUtils.hasText(configured.subject())
                    ? configured.subject()
                    : "Welcome!";
            String emailContent = configured != null && configured.bodyCustomised() && StringUtils.hasText(configured.htmlBody())
                    ? configured.htmlBody()
                    : templateEngine.process("welcome", context);
            sendEmailInternal(EmailType.WELCOME, to, subject, emailContent);
            log.info("Welcome email sent to: {}", to);
        } catch (MessagingException e) {
            log.error("Failed to send welcome email to: {}", to, e);
            log.warn("Continuing despite welcome email failure");
        }
    }

    @Async
    @Override
    public void sendHtmlEmail(String to, String subject, String htmlBody) {
        try {
            sendEmailInternal(EmailType.GENERAL, to, subject, htmlBody);
            log.info("HTML email sent to: {} with subject: {}", to, subject);
        } catch (MessagingException e) {
            log.error("Failed to send HTML email to: {}", to, e);
            throw new RuntimeException("Failed to send HTML email", e);
        }
    }

    @Async
    @Override
    public void sendBillingEmail(String to, String subject, String htmlBody) {
        try {
            if (isSuppressed(to, subject)) {
                return;
            }
            platformEmailSender.send(new OutboundEmail(EmailType.BILLING, defaultFromEmail, to, stripCrLf(subject),
                    htmlBody, Map.of(), TenantContext.getCurrentTenantId(), TenantContext.getCurrentGymId()));
            log.info("Billing email sent to: {} with subject: {}", to, subject);
        } catch (Exception e) {
            log.error("Failed to send billing email to: {}", to, e);
        }
    }

    @Async
    @Override
    public void sendSubscriptionRenewalEmail(String to, String organisationName, String planName,
            LocalDate renewalDate, BigDecimal amount) {
        try {
            String formattedDate = renewalDate.format(DateTimeFormatter.ofPattern("MMMM d, yyyy"));
            Context context = new Context();
            context.setVariable("organisationName", organisationName);
            context.setVariable("planName", planName);
            context.setVariable("renewalDate", formattedDate);
            context.setVariable("amount", amount);

            RenderedEmail configured = resolveTemplate(
                    "EMAIL_SUBSCRIPTION_RENEWAL",
                    Map.of(
                            "organisationName", organisationName != null ? organisationName : "",
                            "planName", planName != null ? planName : "",
                            "renewalDate", formattedDate,
                            "amount", amount != null ? amount : ""));
            if (configured != null && !configured.enabled()) {
                log.info("Skipping disabled email template EMAIL_SUBSCRIPTION_RENEWAL for recipient: {}", to);
                return;
            }

            String subject = configured != null && StringUtils.hasText(configured.subject())
                    ? configured.subject()
                    : "Subscription Renewal Notice";
            String emailContent = configured != null && configured.bodyCustomised() && StringUtils.hasText(configured.htmlBody())
                    ? configured.htmlBody()
                    : templateEngine.process("subscription-renewal", context);
            sendEmailInternal(EmailType.SUBSCRIPTION, to, subject, emailContent);
            log.info("Subscription renewal email sent to: {}", to);
        } catch (Exception e) {
            log.error("Failed to send subscription renewal email to: {}", to, e);
        }
    }

    @Async
    @Override
    public void sendTrialEndingEmail(String to, String organisationName, LocalDate trialEndDate) {
        try {
            String formattedDate = trialEndDate.format(DateTimeFormatter.ofPattern("MMMM d, yyyy"));
            Context context = new Context();
            context.setVariable("organisationName", organisationName);
            context.setVariable("trialEndDate", formattedDate);

            RenderedEmail configured = resolveTemplate(
                    "EMAIL_SUBSCRIPTION_TRIAL_ENDING",
                    Map.of(
                            "organisationName", organisationName != null ? organisationName : "",
                            "trialEndDate", formattedDate));
            if (configured != null && !configured.enabled()) {
                log.info("Skipping disabled email template EMAIL_SUBSCRIPTION_TRIAL_ENDING for recipient: {}", to);
                return;
            }

            String subject = configured != null && StringUtils.hasText(configured.subject())
                    ? configured.subject()
                    : "Your Trial is Ending Soon";
            String emailContent = configured != null && configured.bodyCustomised() && StringUtils.hasText(configured.htmlBody())
                    ? configured.htmlBody()
                    : templateEngine.process("subscription-trial-ending", context);
            sendEmailInternal(EmailType.SUBSCRIPTION, to, subject, emailContent);
            log.info("Trial ending email sent to: {}", to);
        } catch (Exception e) {
            log.error("Failed to send trial ending email to: {}", to, e);
        }
    }

    @Async
    @Override
    public void sendSubscriptionExpiredEmail(String to, String organisationName, LocalDate expiryDate) {
        try {
            String formattedDate = expiryDate.format(DateTimeFormatter.ofPattern("MMMM d, yyyy"));
            Context context = new Context();
            context.setVariable("organisationName", organisationName);
            context.setVariable("expiryDate", formattedDate);

            RenderedEmail configured = resolveTemplate(
                    "EMAIL_SUBSCRIPTION_EXPIRED",
                    Map.of(
                            "organisationName", organisationName != null ? organisationName : "",
                            "expiryDate", formattedDate));
            if (configured != null && !configured.enabled()) {
                log.info("Skipping disabled email template EMAIL_SUBSCRIPTION_EXPIRED for recipient: {}", to);
                return;
            }

            String subject = configured != null && StringUtils.hasText(configured.subject())
                    ? configured.subject()
                    : "Subscription Expired";
            String emailContent = configured != null && configured.bodyCustomised() && StringUtils.hasText(configured.htmlBody())
                    ? configured.htmlBody()
                    : templateEngine.process("subscription-expired", context);
            sendEmailInternal(EmailType.SUBSCRIPTION, to, subject, emailContent);
            log.info("Subscription expired email sent to: {}", to);
        } catch (Exception e) {
            log.error("Failed to send subscription expired email to: {}", to, e);
        }
    }

    private RenderedEmail resolveTemplate(String templateKey, Map<String, Object> variables) {
        if (messageTemplateConfigApi == null) {
            return null;
        }
        try {
            return messageTemplateConfigApi.renderEmail(templateKey, TenantContext.getCurrentTenantId(), variables);
        } catch (Exception e) {
            log.warn("Could not resolve configured email template {} — falling back to built-in template: {}",
                    templateKey, e.getMessage());
            return null;
        }
    }

    @Async
    public void sendMarketingHtmlEmail(String to, String subject, String htmlBody, String unsubscribeUrl) {
        try {
            sendEmailInternal(EmailType.MARKETING, to, subject, htmlBody, unsubscribeUrl);
            log.info("Marketing HTML email sent to: {} with subject: {}", to, subject);
        } catch (MessagingException e) {
            log.error("Failed to send marketing HTML email to: {}", to, e);
            throw new RuntimeException("Failed to send marketing HTML email", e);
        }
    }

    private boolean sendEmailInternal(EmailType type, String to, String subject, String content)
            throws MessagingException {
        return sendEmailInternal(type, to, subject, content, null);
    }

    /** @return false when the email was skipped because the recipient is suppressed */
    private boolean sendEmailInternal(EmailType type, String to, String subject, String content, String unsubscribeUrl)
            throws MessagingException {
        if (isSuppressed(to, subject)) {
            return false;
        }

        UUID organisationId = TenantContext.getCurrentTenantId();
        UUID gymId = TenantContext.getCurrentGymId();

        Optional<WhitelabelProfile> whitelabelOpt = whitelabelApi.findProfile(organisationId, gymId);

        // RFC 8058 one-click unsubscribe headers, if an unsubscribe link is supplied
        Map<String, String> headers = Map.of();
        if (StringUtils.hasText(unsubscribeUrl)) {
            headers = Map.of(
                    "List-Unsubscribe", "<" + stripCrLf(unsubscribeUrl) + ">, <mailto:unsubscribe@gymmatehub.com>",
                    "List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        }

        if (whitelabelOpt.isPresent() && whitelabelOpt.get().smtpEnabled()) {
            WhitelabelProfile settings = whitelabelOpt.get();
            JavaMailSender tenantMailSender = whitelabelApi.findTenantMailSender(organisationId, gymId).orElseThrow();

            String from = StringUtils.hasText(settings.smtpFromEmail())
                    ? settings.smtpFromEmail()
                    : (StringUtils.hasText(settings.smtpUsername()) ? settings.smtpUsername() : defaultFromEmail);

            if (StringUtils.hasText(settings.smtpFromName())) {
                from = settings.smtpFromName() + " <" + from + ">";
            } else if (StringUtils.hasText(settings.brandName())) {
                from = settings.brandName() + " <" + from + ">";
            }

            OutboundEmail email = new OutboundEmail(type, from, to, stripCrLf(subject), content, headers,
                    organisationId, gymId);
            tenantMailSender.send(MimeEmailComposer.compose(tenantMailSender, email));
            return true;
        }

        platformEmailSender.send(new OutboundEmail(type, defaultFromEmail, to, stripCrLf(subject), content, headers,
                organisationId, gymId));
        return true;
    }

    /** Deliverability check: emails to actively suppressed recipients are skipped. */
    private boolean isSuppressed(String to, String subject) {
        if (!suppressionService.isSuppressed(to)) {
            return false;
        }
        log.warn("Suppressed email recipient detected [{}]. Aborting outbound send for subject: {}", to, subject);
        return true;
    }

    private static String stripCrLf(String value) {
        return value == null ? "" : value.replace("\r", "").replace("\n", "");
    }
}
