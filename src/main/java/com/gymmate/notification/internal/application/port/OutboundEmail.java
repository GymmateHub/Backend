package com.gymmate.notification.internal.application.port;

import java.util.Map;
import java.util.UUID;

/**
 * A rendered email, ready for a provider.
 *
 * @param headers        extra message headers (e.g. List-Unsubscribe); empty when there are none
 * @param organisationId tenant context of the send, null for unauthenticated requests
 * @param gymId          gym context of the send, null when there is none
 */
public record OutboundEmail(
        EmailType type,
        String from,
        String to,
        String subject,
        String html,
        Map<String, String> headers,
        UUID organisationId,
        UUID gymId) {

    /** Leaves out the content: it can hold one-time codes and reset links, which must not reach the logs. */
    @Override
    public String toString() {
        return "OutboundEmail[type=" + type + ", to=" + to + "]";
    }
}
