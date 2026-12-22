package com.gymmate.notification.internal.infrastructure.integration;

import com.gymmate.notification.internal.application.port.EmailType;
import com.gymmate.notification.internal.application.port.OutboundEmail;
import com.gymmate.notification.internal.application.port.PlatformEmailSender;
import jakarta.mail.MessagingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Sends the email types listed in {@code app.email.resend.routes} through Resend and everything
 * else over SMTP. SMTP also takes over when Resend doesn't accept an email, and carries all
 * email while Resend has no API key.
 */
@Component
@Primary
@Slf4j
public class RoutingPlatformEmailSender implements PlatformEmailSender {

    private final ResendEmailSender resend;
    private final SmtpPlatformEmailSender smtp;
    private final Set<EmailType> resendRoutes;

    public RoutingPlatformEmailSender(
            ResendEmailSender resend,
            SmtpPlatformEmailSender smtp,
            @Value("${app.email.resend.routes:OTP,PASSWORD_RESET,WELCOME,SUBSCRIPTION,BILLING,GENERAL}") Set<EmailType> resendRoutes) {
        this.resend = resend;
        this.smtp = smtp;
        this.resendRoutes = resendRoutes;
        log.info("Platform email: {}", resend.isConfigured()
                ? "Resend for " + resendRoutes + ", SMTP for the rest"
                : "SMTP only (no Resend API key)");
    }

    @Override
    public void send(OutboundEmail email) throws MessagingException {
        if (!resend.isConfigured() || !resendRoutes.contains(email.type())) {
            smtp.send(email);
            return;
        }
        try {
            resend.send(email);
        } catch (RuntimeException resendFailure) {
            log.error("Resend failed for {}, falling back to SMTP", email, resendFailure);
            try {
                smtp.send(email);
            } catch (MessagingException | RuntimeException smtpFailure) {
                smtpFailure.addSuppressed(resendFailure);
                throw smtpFailure;
            }
        }
    }
}
