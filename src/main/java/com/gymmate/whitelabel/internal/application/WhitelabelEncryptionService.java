package com.gymmate.whitelabel.internal.application;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;

/**
 * Service for encrypting and decrypting sensitive credentials (SMTP passwords,
 * WhatsApp API keys, Newsletter API keys) at rest using AES-256-GCM with per-ciphertext
 * random 96-bit IVs ({@code v2:} prefix). Supports decrypting legacy ECB ciphertexts for
 * seamless rotation.
 */
@Service
@Slf4j
public class WhitelabelEncryptionService {

    private static final String GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String LEGACY_ECB_TRANSFORMATION = "AES";
    private static final String V2_PREFIX = "v2:";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final Set<String> KNOWN_INSECURE_DEFAULTS = Set.of(
            "GymMateWhitelabelEncryptionKey2026!",
            "changeme",
            "default");

    private final SecretKeySpec gcmKeySpec;
    private final SecretKeySpec legacyEcbKeySpec;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public WhitelabelEncryptionService(
            @Value("${app.whitelabel.encryption-key:}") String secretKey,
            Environment environment) {
        boolean isProd = environment != null
                && environment.acceptsProfiles(Profiles.of("prod", "production"));
        String effectiveKey = secretKey;
        if (!StringUtils.hasText(effectiveKey) || KNOWN_INSECURE_DEFAULTS.contains(effectiveKey)) {
            if (isProd) {
                throw new IllegalStateException(
                        "CRITICAL SECURITY ERROR: APP_WHITELABEL_ENCRYPTION_KEY must be set to a strong, unique secret in production.");
            }
            if (!StringUtils.hasText(effectiveKey)) {
                log.warn("APP_WHITELABEL_ENCRYPTION_KEY is not set; using ephemeral-dev key (non-production only)");
                effectiveKey = "GymMateDevOnlyWhitelabelKey!DoNotUseInProd";
            } else {
                log.warn("Default whitelabel encryption key detected in non-production profile");
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(effectiveKey.getBytes(StandardCharsets.UTF_8));
            this.gcmKeySpec = new SecretKeySpec(digest, "AES"); // 256-bit AES-GCM key
            this.legacyEcbKeySpec = new SecretKeySpec(Arrays.copyOf(digest, 16), "AES");
        } catch (Exception e) {
            log.error("Failed to initialize WhitelabelEncryptionService secret key", e);
            throw new RuntimeException("Failed to initialize Whitelabel Encryption Service", e);
        }
    }

    public WhitelabelEncryptionService(String secretKey) {
        this(secretKey, null);
    }

    /**
     * Encrypt a plaintext secret using AES-256-GCM with a random 96-bit IV.
     */
    public String encrypt(String plainText) {
        if (!StringUtils.hasText(plainText)) {
            return null;
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, gcmKeySpec, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] cipherBytes = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[iv.length + cipherBytes.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherBytes, 0, combined, iv.length, cipherBytes.length);

            return V2_PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            log.error("Error encrypting secret data", e);
            throw new RuntimeException("Error encrypting secret data", e);
        }
    }

    /**
     * Decrypt an encrypted secret (supports {@code v2:} AES-GCM and legacy AES-ECB rows).
     */
    public String decrypt(String encryptedText) {
        if (!StringUtils.hasText(encryptedText)) {
            return null;
        }
        try {
            if (encryptedText.startsWith(V2_PREFIX)) {
                byte[] combined = Base64.getDecoder().decode(encryptedText.substring(V2_PREFIX.length()));
                if (combined.length <= GCM_IV_LENGTH) {
                    throw new IllegalArgumentException("Malformed v2 ciphertext");
                }
                byte[] iv = Arrays.copyOfRange(combined, 0, GCM_IV_LENGTH);
                byte[] cipherBytes = Arrays.copyOfRange(combined, GCM_IV_LENGTH, combined.length);

                Cipher cipher = Cipher.getInstance(GCM_TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, gcmKeySpec, new GCMParameterSpec(GCM_TAG_BITS, iv));
                byte[] original = cipher.doFinal(cipherBytes);
                return new String(original, StandardCharsets.UTF_8);
            }

            // Legacy AES/ECB decryption fallback for pre-migration rows
            Cipher legacyCipher = Cipher.getInstance(LEGACY_ECB_TRANSFORMATION);
            legacyCipher.init(Cipher.DECRYPT_MODE, legacyEcbKeySpec);
            byte[] original = legacyCipher.doFinal(Base64.getDecoder().decode(encryptedText));
            return new String(original, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("Error decrypting secret data", e);
            throw new RuntimeException("Error decrypting secret data", e);
        }
    }

    /**
     * Mask sensitive strings for REST API responses (e.g. "••••••••").
     */
    public String mask(String secret) {
        if (!StringUtils.hasText(secret)) {
            return null;
        }
        return "••••••••";
    }
}
