package com.gymmate.notification.internal.infrastructure.integration;

import com.gymmate.notification.internal.application.MimeEmailComposer;
import com.gymmate.notification.internal.application.port.EmailType;
import com.gymmate.notification.internal.application.port.OutboundEmail;
import com.gymmate.notification.internal.application.port.PlatformEmailSender;
import com.gymmate.notification.internal.application.port.SesConfigurationSetResolver;
import com.gymmate.notification.internal.application.port.SesTenantResolver;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Platform email over SMTP (Mailtrap or AWS SES), using the sender Spring Boot configures from
 * {@code spring.mail.*} in application-email-config.yml.
 */
@Component
@RequiredArgsConstructor
public class SmtpPlatformEmailSender implements PlatformEmailSender {

    private final JavaMailSender mailSender;
    private final SesTenantResolver sesTenantResolver;
    private final SesConfigurationSetResolver sesConfigurationSetResolver;

    @Override
    public void send(OutboundEmail email) throws MessagingException {
        MimeMessage message = MimeEmailComposer.compose(mailSender, email);

        // AWS SES Tenant, Configuration Set, and tag headers
        String sesTenant = sesTenantResolver.resolveTenant(email.organisationId(), email.gymId());
        if (StringUtils.hasText(sesTenant)) {
            message.setHeader("X-SES-TENANT", sesTenant);
        }
        String sesConfigSet = sesConfigurationSetResolver.resolveConfigurationSet(email.organisationId(), email.gymId());
        if (StringUtils.hasText(sesConfigSet)) {
            message.setHeader("X-SES-CONFIGURATION-SET", sesConfigSet);
        }
        message.setHeader("X-SES-MESSAGE-TAGS",
                "app=" + (StringUtils.hasText(sesTenant) ? sesTenant : "gymmatehub")
                        + ",type=" + (email.type() == EmailType.BILLING ? "payment" : "transactional"));

        mailSender.send(message);
    }
}
