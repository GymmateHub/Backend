package com.gymmate.notification.internal.application;

import com.gymmate.notification.internal.application.port.OutboundEmail;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.util.Map;

/** Builds the MIME message for SMTP delivery, through the platform's sender or a tenant's own. */
public final class MimeEmailComposer {

    private MimeEmailComposer() {
    }

    public static MimeMessage compose(JavaMailSender mailSender, OutboundEmail email) throws MessagingException {
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

        helper.setFrom(email.from());
        helper.setTo(email.to());
        helper.setSubject(email.subject());
        helper.setText(email.html(), true);
        if (EmailLogo.isReferencedBy(email.html())) {
            // after setText, as Spring requires
            helper.addInline(EmailLogo.CONTENT_ID, EmailLogo.IMAGE, EmailLogo.CONTENT_TYPE);
        }
        for (Map.Entry<String, String> header : email.headers().entrySet()) {
            message.setHeader(header.getKey(), header.getValue());
        }
        return message;
    }
}
