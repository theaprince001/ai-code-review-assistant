package com.prince.codereview.review;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitHubPatEncryptionServiceTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void encryptsWithRandomNonceAndDecryptsTheStoredPat() {
        GitHubPatEncryptionService service = new GitHubPatEncryptionService(KEY);

        String encrypted = service.encrypt("synthetic-github-pat");

        assertThat(encrypted).startsWith("v1:").doesNotContain("synthetic-github-pat");
        assertThat(service.encrypt("synthetic-github-pat")).isNotEqualTo(encrypted);
        assertThat(service.decrypt(encrypted)).isEqualTo("synthetic-github-pat");
    }

    @Test
    void failsClearlyForMissingOrInvalidEncryptionKeys() {
        assertThatThrownBy(() -> new GitHubPatEncryptionService("").encrypt("synthetic-github-pat"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITHUB_PAT_ENCRYPTION_KEY");
        assertThatThrownBy(() -> new GitHubPatEncryptionService("bad-key").decrypt("v1:invalid"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new GitHubPatEncryptionService(Base64.getEncoder().encodeToString(new byte[16]))
                .encrypt("synthetic-github-pat"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly 32 bytes");
    }

    @Test
    void rejectsValuesThatDoNotUseTheVersionedEncryptedFormat() {
        GitHubPatEncryptionService service = new GitHubPatEncryptionService(KEY);

        assertThatThrownBy(() -> service.decrypt("legacy-ciphertext"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported encrypted format");
    }

    @Test
    void rejectsCorruptedCiphertextAndCiphertextEncryptedWithAnotherKey() {
        String encrypted = new GitHubPatEncryptionService(KEY).encrypt("synthetic-github-pat");
        String changedCiphertext = encrypted.substring(0, 6)
                + (encrypted.charAt(6) == 'A' ? 'B' : 'A') + encrypted.substring(7);
        GitHubPatEncryptionService differentKey = new GitHubPatEncryptionService(
                Base64.getEncoder().encodeToString(new byte[]{1, 0, 0, 0, 0, 0, 0, 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}));

        assertThatThrownBy(() -> new GitHubPatEncryptionService(KEY).decrypt(changedCiphertext))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored GitHub PAT cannot be decrypted; verify the encryption key");
        assertThatThrownBy(() -> differentKey.decrypt(encrypted))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored GitHub PAT cannot be decrypted; verify the encryption key");
    }
}
