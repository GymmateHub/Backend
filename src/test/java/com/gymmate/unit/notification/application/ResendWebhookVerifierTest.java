package com.gymmate.unit.notification.application;

import com.gymmate.notification.internal.application.ResendWebhookVerifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** Uses the example from Svix's documentation, so the scheme is checked against theirs, not ours. */
@DisplayName("ResendWebhookVerifier")
class ResendWebhookVerifierTest {

    private static final String SECRET = "whsec_plJ3nmyCDGBKInavdOK15jsl";
    private static final String ID = "msg_loFOjxBNrRLzqYUf";
    private static final long SENT_AT = 1731705121L;
    private static final String TIMESTAMP = Long.toString(SENT_AT);
    private static final String SIGNATURE = "v1,rAvfW3dJ/X/qxhsaXPOyyCGmRKsaKWcsNccKXlIktD0=";
    private static final byte[] BODY =
            "{\"event_type\":\"ping\",\"data\":{\"success\":true}}".getBytes(StandardCharsets.UTF_8);

    private static ResendWebhookVerifier verifier(String secret, long now) {
        return new ResendWebhookVerifier(secret, Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("accepts the documented example, also among several signatures")
    void acceptsValidSignature() {
        ResendWebhookVerifier verifier = verifier(SECRET, SENT_AT + 10);

        assertThat(verifier.isValid(ID, TIMESTAMP, SIGNATURE, BODY)).isTrue();
        assertThat(verifier.isValid(ID, TIMESTAMP, "v1,b3RoZXI= " + SIGNATURE, BODY)).isTrue();
    }

    @Test
    @DisplayName("rejects changed, missing or malformed input")
    void rejectsTampering() {
        ResendWebhookVerifier verifier = verifier(SECRET, SENT_AT);

        assertThat(verifier.isValid(ID, TIMESTAMP, SIGNATURE, "{}".getBytes(StandardCharsets.UTF_8))).isFalse();
        assertThat(verifier.isValid("msg_other", TIMESTAMP, SIGNATURE, BODY)).isFalse();
        assertThat(verifier.isValid(ID, Long.toString(SENT_AT + 1), SIGNATURE, BODY)).isFalse();
        assertThat(verifier.isValid(ID, "soon", SIGNATURE, BODY)).isFalse();
        assertThat(verifier.isValid(ID, Long.toString(Long.MIN_VALUE), SIGNATURE, BODY)).isFalse();
        assertThat(verifier.isValid(ID, TIMESTAMP, "", BODY)).isFalse();
        assertThat(verifier.isValid(null, null, null, BODY)).isFalse();
    }

    @Test
    @DisplayName("rejects replays of old requests")
    void rejectsOldTimestamps() {
        assertThat(verifier(SECRET, SENT_AT + 301).isValid(ID, TIMESTAMP, SIGNATURE, BODY)).isFalse();
        assertThat(verifier(SECRET, SENT_AT - 301).isValid(ID, TIMESTAMP, SIGNATURE, BODY)).isFalse();
    }

    @Test
    @DisplayName("rejects everything without a usable secret")
    void rejectsWithoutSecret() {
        assertThat(verifier("", SENT_AT).isValid(ID, TIMESTAMP, SIGNATURE, BODY)).isFalse();
        assertThat(verifier("whsec_not base64!", SENT_AT).isValid(ID, TIMESTAMP, SIGNATURE, BODY)).isFalse();
    }
}
