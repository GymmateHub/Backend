package com.gymmate.whitelabel.internal.infrastructure.integration;

import com.gymmate.whitelabel.internal.application.port.TenantMailSenders;
import com.gymmate.whitelabel.internal.application.WhitelabelEncryptionService;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.whitelabel.internal.domain.SmtpSecurity;
import com.gymmate.whitelabel.internal.domain.WhitelabelSettings;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Factory for creating dynamic, tenant-specific JavaMailSender instances
 * using the Organisation or Gym's configured SMTP settings.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DynamicMailSenderFactory implements TenantMailSenders {

    private static final Set<Integer> ALLOWED_SMTP_PORTS = Set.of(25, 465, 587, 2525);

    private final WhitelabelEncryptionService encryptionService;
    private final Map<String, JavaMailSender> senderCache = new ConcurrentHashMap<>();

    @Override
    public JavaMailSender getMailSender(WhitelabelSettings settings) {
        if (settings == null || !settings.isSmtpEnabled() || !StringUtils.hasText(settings.getSmtpHost())) {
            throw new DomainException("SMTP_NOT_CONFIGURED",
                    "Custom SMTP settings are not configured or enabled for this tenant.");
        }

        String cacheKey = getCacheKey(settings);
        return senderCache.computeIfAbsent(cacheKey, key -> buildMailSender(settings));
    }

    @Override
    public void evictCache(UUID organisationId, UUID gymId) {
        String prefix = organisationId + ":" + (gymId != null ? gymId : "org");
        senderCache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    public void testSmtpConnection(
            String host,
            Integer port,
            String username,
            String password,
            SmtpSecurity security,
            String fromEmail,
            String recipientEmail) {

        if (!StringUtils.hasText(host)) {
            throw new DomainException("INVALID_SMTP_CONFIG", "SMTP Host is required");
        }

        int smtpPort = resolvePort(port, security);
        validateOutboundSmtpTarget(host, smtpPort);

        JavaMailSenderImpl sender = createConfiguredSender(host.trim(), smtpPort, username, password, security);

        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            String senderAddr = StringUtils.hasText(fromEmail) ? fromEmail : "noreply@gymmate.com";

            helper.setFrom(senderAddr);
            helper.setTo(recipientEmail);
            helper.setSubject("GymMate Whitelabel SMTP Connection Test");
            helper.setText("<h3>SMTP Connection Test</h3><p>Your custom SMTP settings have been validated successfully!</p>", true);

            sender.send(message);
            log.info("Test SMTP email sent successfully to {}", recipientEmail);
        } catch (Exception e) {
            log.error("Failed SMTP connection test to {}:{}", host, smtpPort, e);
            throw new DomainException("SMTP_TEST_FAILED", "Failed to connect or send test email with the provided SMTP settings.");
        }
    }

    private JavaMailSender buildMailSender(WhitelabelSettings settings) {
        SmtpSecurity security = settings.getSmtpSecurity() != null ? settings.getSmtpSecurity() : SmtpSecurity.STARTTLS;
        int smtpPort = resolvePort(settings.getSmtpPort(), security);
        validateOutboundSmtpTarget(settings.getSmtpHost(), smtpPort);

        String decryptedPassword = StringUtils.hasText(settings.getSmtpPasswordEncrypted())
                ? encryptionService.decrypt(settings.getSmtpPasswordEncrypted())
                : null;

        return createConfiguredSender(
                settings.getSmtpHost().trim(),
                smtpPort,
                settings.getSmtpUsername(),
                decryptedPassword,
                security);
    }

    private static int resolvePort(Integer port, SmtpSecurity security) {
        return (port != null && port > 0) ? port : (security == SmtpSecurity.SSL ? 465 : 587);
    }

    private static JavaMailSenderImpl createConfiguredSender(
            String host,
            int smtpPort,
            String username,
            String password,
            SmtpSecurity security) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(smtpPort);

        if (StringUtils.hasText(username)) {
            sender.setUsername(username);
        }
        if (StringUtils.hasText(password)) {
            sender.setPassword(password);
        }

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", String.valueOf(StringUtils.hasText(username)));
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "5000");
        props.put("mail.smtp.writetimeout", "5000");

        if (security == SmtpSecurity.SSL) {
            props.put("mail.smtp.ssl.enable", "true");
            props.put("mail.smtp.ssl.checkserveridentity", "true");
            props.put("mail.smtp.socketFactory.port", String.valueOf(smtpPort));
            props.put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory");
        } else if (security == SmtpSecurity.STARTTLS) {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
            props.put("mail.smtp.ssl.checkserveridentity", "true");
        }

        return sender;
    }

    private void validateOutboundSmtpTarget(String host, int port) {
        if (!ALLOWED_SMTP_PORTS.contains(port)) {
            throw new DomainException("INVALID_SMTP_PORT", "SMTP port must be one of 25, 465, 587, or 2525");
        }
        String trimmed = host == null ? "" : host.trim();
        if (trimmed.isEmpty() || trimmed.equalsIgnoreCase("localhost")) {
            throw new DomainException("INVALID_SMTP_HOST", "SMTP host is invalid or restricted");
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(trimmed);
            for (InetAddress addr : addresses) {
                if (isRestrictedAddress(addr)) {
                    throw new DomainException("INVALID_SMTP_HOST", "SMTP host resolves to a restricted network address");
                }
            }
        } catch (UnknownHostException e) {
            throw new DomainException("INVALID_SMTP_HOST", "Unable to resolve SMTP host");
        }
    }

    private static boolean isRestrictedAddress(InetAddress addr) {
        if (addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            if (b0 == 0 || (b0 == 100 && b1 >= 64 && b1 <= 127)) {
                return true;
            }
        }
        if (bytes.length == 16) {
            int b0 = bytes[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }

    private String getCacheKey(WhitelabelSettings settings) {
        return settings.getOrganisationId() + ":" + (settings.getGymId() != null ? settings.getGymId() : "org")
                + ":" + settings.getSmtpHost() + ":" + settings.getSmtpPort() + ":" + settings.getUpdatedAt();
    }
}
