package com.gymmate.notification.internal.application.port;

/** What an outbound email is for. Decides which provider carries it (see {@code app.email.resend.routes}). */
public enum EmailType {
    OTP,
    PASSWORD_RESET,
    WELCOME,
    SUBSCRIPTION,
    /** Pre-rendered HTML from other modules: invites, notifications. */
    GENERAL,
    MARKETING
}
