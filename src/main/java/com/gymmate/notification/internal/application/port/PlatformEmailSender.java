package com.gymmate.notification.internal.application.port;

import jakarta.mail.MessagingException;

/** Sends an email from the platform's own address. Tenants with their own SMTP don't go through here. */
public interface PlatformEmailSender {

    /** Returns once a provider has accepted the email, and throws if none did. */
    void send(OutboundEmail email) throws MessagingException;
}
