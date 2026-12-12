package com.gymmate.notification.internal.application;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

/**
 * Generates and verifies HMAC-SHA256 tokens for one-click email unsubscribe links so
 * unauthenticated callers cannot suppress arbitrary user email addresses.
 */
@Service
@Slf4j
public class UnsubscribeTokenService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final long DEFAULT_TTL_SECONDS = 90L * 24 * 60 * 60; // 90 days

    private final byte[] secretKey;

    public UnsubscribeTokenService(
            @Value("${app.email.unsubscribe-secret:${jwt.secret:}}") String secret) {
        if (secret == null || secret.isBlank()) {
            this.secretKey = new byte[0];
        } else {
            this.secretKey = secret.getBytes(StandardCharsets.UTF_8);
        }
    }

    public String generateToken(String email) {
        if (secretKey.length == 0 || email == null || email.isBlank()) {
            throw new IllegalStateException("Cannot generate unsubscribe token without configured secret and email");
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        long exp = Instant.now().getEpochSecond() + DEFAULT_TTL_SECONDS;
        String payload = normalizedEmail + "|" + exp;
        String encodedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String sig = sign(encodedPayload);
        return encodedPayload + "." + sig;
    }

    public boolean verifyToken(String email, String token) {
        if (secretKey.length == 0 || email == null || email.isBlank() || token == null || token.isBlank()) {
            return false;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 2) {
            return false;
        }
        try {
            String expectedSig = sign(parts[0]);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[1].getBytes(StandardCharsets.UTF_8))) {
                return false;
            }
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            int sep = payload.lastIndexOf('|');
            if (sep <= 0) {
                return false;
            }
            String tokenEmail = payload.substring(0, sep);
            long exp = Long.parseLong(payload.substring(sep + 1));
            if (Instant.now().getEpochSecond() > exp) {
                return false;
            }
            return tokenEmail.equalsIgnoreCase(email.trim());
        } catch (Exception e) {
            log.debug("Invalid unsubscribe token: {}", e.getMessage());
            return false;
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretKey, HMAC_ALG));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign unsubscribe token", e);
        }
    }
}
