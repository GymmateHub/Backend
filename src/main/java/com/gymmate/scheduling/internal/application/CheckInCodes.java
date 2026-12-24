package com.gymmate.scheduling.internal.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;

/**
 * The code a session's check-in screen shows. It changes every 30 seconds and is signed rather
 * than stored: anyone can photograph it, so it has to stop working soon after.
 */
@Component
class CheckInCodes {

  static final Duration LIFETIME = Duration.ofSeconds(30);

  private static final String ALGORITHM = "HmacSHA256";
  private static final int CODE_BYTES = 12;

  private final SecretKeySpec key;

  CheckInCodes(@Value("${jwt.secret}") String secret) {
    this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
  }

  /** The current code and the ones after it, in order. */
  List<String> from(UUID sessionId, Instant now, int count) {
    long slot = slot(now);
    return LongStream.range(slot, slot + count).mapToObj(s -> sign(sessionId, s)).toList();
  }

  /** The code on the screen now, or the one before it: scanning and sending take a moment. */
  boolean isValid(UUID sessionId, String code, Instant now) {
    long slot = slot(now);
    byte[] given = code.getBytes(StandardCharsets.UTF_8);
    return LongStream.of(slot, slot - 1)
        .anyMatch(s -> MessageDigest.isEqual(sign(sessionId, s).getBytes(StandardCharsets.UTF_8), given));
  }

  static Duration leftOfCurrent(Instant now) {
    return LIFETIME.minusSeconds(now.getEpochSecond() % LIFETIME.toSeconds());
  }

  private static long slot(Instant now) {
    return now.getEpochSecond() / LIFETIME.toSeconds();
  }

  private String sign(UUID sessionId, long slot) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      byte[] signature = mac.doFinal(("class-check-in|" + sessionId + "|" + slot).getBytes(StandardCharsets.UTF_8));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(signature, CODE_BYTES));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Can't sign check-in codes", e);
    }
  }
}
