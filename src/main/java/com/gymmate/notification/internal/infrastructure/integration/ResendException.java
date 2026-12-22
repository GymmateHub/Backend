package com.gymmate.notification.internal.infrastructure.integration;

/** Resend did not accept an email. The message never includes the email's content. */
public class ResendException extends RuntimeException {

    public ResendException(String message) {
        super(message);
    }

    public ResendException(String message, Throwable cause) {
        super(message, cause);
    }
}
