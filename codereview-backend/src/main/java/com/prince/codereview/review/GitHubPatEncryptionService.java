package com.prince.codereview.review;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

@Service
public class GitHubPatEncryptionService {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final String encodedKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public GitHubPatEncryptionService(@Value("${github.pat-encryption-key:}") String encodedKey) {
        this.encodedKey = encodedKey == null ? "" : encodedKey.trim();
    }

    public String encrypt(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("GitHub PAT is required");
        }
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            byte[] encoded = Arrays.copyOf(iv, iv.length + ciphertext.length);
            System.arraycopy(ciphertext, 0, encoded, iv.length, ciphertext.length);
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(encoded);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("GitHub PAT encryption failed", exception);
        }
    }

    public String decrypt(String encryptedToken) {
        if (encryptedToken == null || !encryptedToken.startsWith(PREFIX)) {
            throw new IllegalStateException("Stored GitHub PAT uses an unsupported encrypted format");
        }
        try {
            byte[] encoded = Base64.getUrlDecoder().decode(encryptedToken.substring(PREFIX.length()));
            if (encoded.length <= IV_BYTES) {
                throw new IllegalStateException("Stored GitHub PAT has an invalid encrypted format");
            }
            byte[] iv = Arrays.copyOf(encoded, IV_BYTES);
            byte[] ciphertext = Arrays.copyOfRange(encoded, IV_BYTES, encoded.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | GeneralSecurityException exception) {
            throw new IllegalStateException("Stored GitHub PAT cannot be decrypted; verify the encryption key", exception);
        }
    }

    private SecretKey key() {
        if (encodedKey.isBlank()) {
            throw new IllegalStateException("GITHUB_PAT_ENCRYPTION_KEY must be configured to publish GitHub feedback");
        }
        try {
            byte[] keyBytes = Base64.getDecoder().decode(encodedKey);
            if (keyBytes.length != 32) {
                throw new IllegalStateException("GITHUB_PAT_ENCRYPTION_KEY must be base64 for exactly 32 bytes");
            }
            return new SecretKeySpec(keyBytes, "AES");
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("GITHUB_PAT_ENCRYPTION_KEY must be valid base64 for exactly 32 bytes");
        }
    }
}
