package com.gymmate.whitelabel.internal.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WhitelabelEncryptionServiceTest {

    private WhitelabelEncryptionService encryptionService;

    @BeforeEach
    void setUp() {
        encryptionService = new WhitelabelEncryptionService("TestSecretEncryptionKey123!");
    }

    @Test
    void testEncryptAndDecrypt() {
        String plainText = "MySuperSecretSmtpPassword123!";
        String encrypted1 = encryptionService.encrypt(plainText);
        String encrypted2 = encryptionService.encrypt(plainText);

        assertNotNull(encrypted1);
        assertTrue(encrypted1.startsWith("v2:"));
        assertNotEquals(plainText, encrypted1);
        assertNotEquals(encrypted1, encrypted2, "GCM encryption must use a unique IV per call");

        assertEquals(plainText, encryptionService.decrypt(encrypted1));
        assertEquals(plainText, encryptionService.decrypt(encrypted2));
    }

    @Test
    void testDecryptsLegacyEcbCiphertext() throws Exception {
        byte[] keyBytes = java.security.MessageDigest.getInstance("SHA-256")
                .digest("TestSecretEncryptionKey123!".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        javax.crypto.spec.SecretKeySpec legacySpec = new javax.crypto.spec.SecretKeySpec(
                java.util.Arrays.copyOf(keyBytes, 16), "AES");
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, legacySpec);
        String legacyCiphertext = java.util.Base64.getEncoder().encodeToString(
                cipher.doFinal("LegacyPassword!".getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        assertEquals("LegacyPassword!", encryptionService.decrypt(legacyCiphertext));
    }

    @Test
    void testMaskSecret() {
        String secret = "secretApiKey123";
        String masked = encryptionService.mask(secret);
        assertEquals("••••••••", masked);
    }
}
