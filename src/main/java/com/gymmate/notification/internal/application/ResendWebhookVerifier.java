package com.gymmate.notification.internal.application;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;

/**
 * Checks that a webhook really comes from Resend, which signs them the Svix way
 * (https://docs.svix.com/receiving/verifying-payloads/how-manual): HMAC-SHA256 over
 * {@code id.timestamp.body}. Rejects everything until {@code RESEND_WEBHOOK_SECRET} is set.
 */
@Component
@Slf4j
public class ResendWebhookVerifier {

    private static final String SECRET_PREFIX = "whsec_";
    private static final String SIGNATURE_PREFIX = "v1,";
    /** Limits replays of a captured request. */
    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private final byte[] key;
    private final Clock clock;

    @Autowired
    public ResendWebhookVerifier(@Value("${app.email.resend.webhook-secret:}") String secret) {
        this(secret, Clock.systemUTC());
    }

    public ResendWebhookVerifier(String secret, Clock clock) {
        this.key = decode(secret.trim());
        this.clock = clock;
    }

    /** @param signatures the svix-signature header: space-separated, one per active signing secret */
    public boolean isValid(String id, String timestamp, String signatures, byte[] body) {
        if (key.length == 0 || id == null || timestamp == null || signatures == null || !isRecent(timestamp)) {
            return false;
        }
        byte[] expected = sign(id + "." + timestamp + ".", body);
        for (String signature : signatures.split(" ")) {
            if (signature.startsWith(SIGNATURE_PREFIX) && MessageDigest.isEqual(expected,
                    signature.substring(SIGNATURE_PREFIX.length()).getBytes(StandardCharsets.UTF_8))) {
                return true;
            }
        }
        return false;
    }

    private boolean isRecent(String timestamp) {
        try {
            long age = Math.subtractExact(clock.instant().getEpochSecond(), Long.parseLong(timestamp));
            return age <= TOLERANCE.toSeconds() && age >= -TOLERANCE.toSeconds();
        } catch (NumberFormatException | ArithmeticException e) {
            return false;
        }
    }

    private byte[] sign(String prefix, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(prefix.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encode(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }

    private static byte[] decode(String secret) {
        try {
            return Base64.getDecoder().decode(
                    secret.startsWith(SECRET_PREFIX) ? secret.substring(SECRET_PREFIX.length()) : secret);
        } catch (IllegalArgumentException e) {
            log.error("RESEND_WEBHOOK_SECRET is not a valid signing secret; Resend webhooks will be rejected");
            return new byte[0];
        }
    }
}
