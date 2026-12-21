package com.prince.codereview.auth;

import com.prince.codereview.common.ApiException;
import com.prince.codereview.github.GitHubApiClient;
import com.prince.codereview.model.Repository;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.PullRequestRepository;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import com.prince.codereview.repository.UserRepository;
import com.prince.codereview.repositoryapi.RepositoryManagementService;
import com.prince.codereview.review.GitHubPatEncryptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@org.springframework.boot.test.context.SpringBootTest
@ActiveProfiles("test")
@Import(GitHubAccountIntegrationTest.FakeGitHubConfiguration.class)
class GitHubAccountIntegrationTest {

    private static final AtomicReference<CountDownLatch> CLAIM_BARRIER = new AtomicReference<>();
    private static final AtomicReference<CountDownLatch> CONNECTION_BARRIER = new AtomicReference<>();

    @Autowired private AuthService authService;
    @Autowired private GitHubConnectionService connectionService;
    @Autowired private RepositoryManagementService repositoryService;
    @Autowired private GitHubPatEncryptionService encryptionService;
    @Autowired private UserRepository userRepository;
    @Autowired private RepositoryRepository repositoryRepository;
    @Autowired private PullRequestRepository pullRequestRepository;
    @Autowired private ReviewJobRepository reviewJobRepository;
    @Autowired private ReviewResultRepository reviewResultRepository;
    @Autowired private ReviewCommentRepository reviewCommentRepository;

    @BeforeEach
    void clearDatabase() {
        reviewCommentRepository.deleteAll();
        reviewResultRepository.deleteAll();
        reviewJobRepository.deleteAll();
        pullRequestRepository.deleteAll();
        repositoryRepository.deleteAll();
        userRepository.deleteAll();

    }

    @Test
    void validPatIsValidatedAndEncryptedWithoutReturningIt() {
        long userId = createUser("pat-connect");

        GitHubConnectionResponse response = connectionService.connect(userId, "synthetic-owner-pat");
        var saved = userRepository.findById(userId).orElseThrow();

        assertThat(response.connected()).isTrue();
        assertThat(response.githubUserId()).isEqualTo(501L);
        assertThat(response.githubUsername()).isEqualTo("owner");
        assertThat(saved.getEncryptedPat()).isNotEqualTo("synthetic-owner-pat");
        assertThat(encryptionService.decrypt(saved.getEncryptedPat())).isEqualTo("synthetic-owner-pat");
        assertThat(response.toString()).doesNotContain("synthetic-owner-pat");
    }

    @Test
    void failedOrWrongAccountReplacementPreservesExistingPat() {
        long userId = createUser("pat-replace");
        connectionService.connect(userId, "synthetic-owner-pat");
        String original = userRepository.findById(userId).orElseThrow().getEncryptedPat();

        assertThatThrownBy(() -> connectionService.connect(userId, "synthetic-invalid-pat"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> connectionService.connect(userId, "synthetic-other-account-pat"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("different GitHub account");

        assertThat(userRepository.findById(userId).orElseThrow().getEncryptedPat()).isEqualTo(original);
    }

    @Test
    void concurrentConnectionsCannotReplaceTheFirstVerifiedGitHubIdentity() throws Exception {
        long userId = createUser("pat-race");
        CONNECTION_BARRIER.set(new CountDownLatch(2));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> owner = executor.submit(() -> connect("synthetic-race-owner-pat", userId));
            Future<Boolean> other = executor.submit(() -> connect("synthetic-race-other-account-pat", userId));

            assertThat(java.util.List.of(owner.get(10, TimeUnit.SECONDS), other.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            User saved = userRepository.findById(userId).orElseThrow();
            assertThat(saved.getGithubUserId()).isIn(501L, 502L);
            assertThat(encryptionService.decrypt(saved.getEncryptedPat()))
                    .isEqualTo(saved.getGithubUserId().equals(501L)
                            ? "synthetic-race-owner-pat" : "synthetic-race-other-account-pat");
        } finally {
            CONNECTION_BARRIER.set(null);
            executor.shutdownNow();
        }
    }

    @Test
    void legacyUsernameWithoutImmutableIdentityCannotBeReboundThroughPatConnection() {
        User legacy = new User();
        legacy.setEmail("unverified-" + UUID.randomUUID() + "@example.test");
        legacy.setGithubUsername("owner");
        legacy = userRepository.saveAndFlush(legacy);

        User unverified = legacy;
        assertThatThrownBy(() -> connectionService.connect(unverified.getId(), "synthetic-owner-pat"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("must be verified");
        assertThat(userRepository.findById(legacy.getId()).orElseThrow().getEncryptedPat()).isNull();
    }

    @Test
    void disconnectRemovesCredentialButPreservesRepositoryHistory() {
        long userId = createUser("pat-disconnect");
        connectionService.connect(userId, "synthetic-owner-pat");
        var registration = repositoryService.register(userId, "acme/history");

        connectionService.disconnect(userId);

        assertThat(connectionService.status(userId).connected()).isFalse();
        assertThat(userRepository.findById(userId).orElseThrow().getEncryptedPat()).isNull();
        assertThat(repositoryRepository.findById(registration.id())).isPresent();
    }

    @Test
    void legacyAccountClaimRequiresMatchingGitHubIdentityAndSetsAnInternalLogin() {
        User legacy = new User();
        legacy.setEmail("legacy-" + UUID.randomUUID() + "@example.test");
        legacy.setGithubUsername("owner");
        legacy.setEncryptedPat(encryptionService.encrypt("synthetic-owner-pat"));
        legacy = userRepository.saveAndFlush(legacy);

        User finalLegacy = legacy;
        assertThatThrownBy(() -> authService.claimLegacyAccount(new LegacyClaimRequest(
                finalLegacy.getEmail(), "strong-password-123", "synthetic-other-account-pat")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Email or password is incorrect");

        var claimed = authService.claimLegacyAccount(new LegacyClaimRequest(
                legacy.getEmail(), "strong-password-123", "synthetic-owner-pat"));

        User saved = userRepository.findById(legacy.getId()).orElseThrow();
        assertThat(claimed.user().id()).isEqualTo(legacy.getId());
        assertThat(saved.getPasswordHash()).isNotBlank().isNotEqualTo("strong-password-123");
        assertThat(saved.getGithubUserId()).isEqualTo(501L);
        assertThat(saved.getEmailNormalized()).isEqualTo(legacy.getEmail());
        assertThat(encryptionService.decrypt(saved.getEncryptedPat())).isEqualTo("synthetic-owner-pat");
        User claimedLegacy = legacy;
        assertThatThrownBy(() -> authService.claimLegacyAccount(new LegacyClaimRequest(
                claimedLegacy.getEmail(), "another-password-123", "synthetic-owner-pat")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Email or password is incorrect");
    }

    @Test
    void legacyClaimRejectsUsernameOnlyAndReassignedUsernameProof() {
        User legacy = new User();
        legacy.setEmail("legacy-unbound-" + UUID.randomUUID() + "@example.test");
        legacy.setGithubUsername("owner");
        legacy = userRepository.saveAndFlush(legacy);

        User unboundLegacy = legacy;
        assertThatThrownBy(() -> authService.claimLegacyAccount(new LegacyClaimRequest(
                unboundLegacy.getEmail(), "strong-password-123", "synthetic-owner-pat")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Email or password is incorrect");
        assertThat(userRepository.findById(legacy.getId()).orElseThrow().getPasswordHash()).isNull();

        legacy.setEncryptedPat(encryptionService.encrypt("synthetic-owner-pat"));
        userRepository.saveAndFlush(legacy);
        User historicallyBound = legacy;
        assertThatThrownBy(() -> authService.claimLegacyAccount(new LegacyClaimRequest(
                historicallyBound.getEmail(), "strong-password-123", "synthetic-reassigned-owner-pat")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Email or password is incorrect");
        User unchanged = userRepository.findById(legacy.getId()).orElseThrow();
        assertThat(unchanged.getPasswordHash()).isNull();
        assertThat(unchanged.getGithubUserId()).isNull();
    }

    @Test
    void concurrentLegacyClaimsCanBindAnAccountOnlyOnce() throws Exception {
        User legacy = new User();
        legacy.setEmail("legacy-race-" + UUID.randomUUID() + "@example.test");
        legacy.setGithubUsername("owner");
        legacy.setEncryptedPat(encryptionService.encrypt("synthetic-owner-pat"));
        legacy = userRepository.saveAndFlush(legacy);
        String email = legacy.getEmail();
        CLAIM_BARRIER.set(new CountDownLatch(2));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<Boolean> first = executor.submit(() -> claimAfter(start, email));
            Future<Boolean> second = executor.submit(() -> claimAfter(start, email));
            start.countDown();

            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            User saved = userRepository.findById(legacy.getId()).orElseThrow();
            assertThat(saved.getPasswordHash()).isNotBlank();
            assertThat(saved.getGithubUserId()).isEqualTo(501L);
        } finally {
            CLAIM_BARRIER.set(null);
            executor.shutdownNow();
        }

    }

    @Test
    void repositoryRegistrationIsVerifiedOwnerScopedAndReturnsWebhookSecretOnlyOnce() {
        long ownerId = createUser("repo-owner");
        long otherUserId = createUser("repo-other");
        connectionService.connect(ownerId, "synthetic-owner-pat");

        var registration = repositoryService.register(ownerId, "acme/widget");
        Repository saved = repositoryRepository.findById(registration.id()).orElseThrow();
        var details = repositoryService.details(ownerId, registration.id());
        var setup = repositoryService.webhookSetup(ownerId, registration.id());

        assertThat(registration.githubRepositoryId()).isEqualTo(902L);
        assertThat(registration.webhookSecret()).hasSize(43);
        assertThat(saved.getWebhookSecret()).isEqualTo(registration.webhookSecret());
        assertThat(details.toString()).doesNotContain("webhookSecret").doesNotContain(registration.webhookSecret());
        assertThat(setup.url()).endsWith("/api/webhooks/" + registration.id());
        assertThat(setup.events()).containsExactly("pull_request");
        assertThat(setup.actions()).containsExactly("opened", "synchronize");
        assertThat(setup.toString()).doesNotContain(registration.webhookSecret());
        assertThat(repositoryService.list(ownerId, 0, 10, "createdAt,desc").items())
                .singleElement().satisfies(item -> assertThat(item.fullName()).isEqualTo("acme/widget"));
        assertThat(repositoryService.list(otherUserId, 0, 10, "createdAt,desc").items()).isEmpty();
        assertThatThrownBy(() -> repositoryService.details(otherUserId, registration.id()))
                .isInstanceOf(ApiException.class)
                .hasMessage("The requested resource was not found");
        assertThatThrownBy(() -> repositoryService.webhookSetup(otherUserId, registration.id()))
                .isInstanceOf(ApiException.class)
                .hasMessage("The requested resource was not found");
        assertThatThrownBy(() -> repositoryService.rotateWebhookSecret(otherUserId, registration.id()))
                .isInstanceOf(ApiException.class)
                .hasMessage("The requested resource was not found");
        assertThatThrownBy(() -> repositoryService.register(ownerId, "acme/widget"))
                .isInstanceOf(DataIntegrityViolationException.class);

        String rotated = repositoryService.rotateWebhookSecret(ownerId, registration.id());
        assertThat(rotated).isNotEqualTo(registration.webhookSecret());
        assertThat(repositoryService.details(ownerId, registration.id()).toString()).doesNotContain(rotated);
        assertThat(repositoryService.setActive(ownerId, registration.id(), false).active()).isFalse();
        assertThat(repositoryRepository.findById(registration.id()).orElseThrow().isActive()).isFalse();
    }

    private long createUser(String prefix) {
        String email = prefix + "-" + java.util.UUID.randomUUID() + "@example.test";
        return authService.register(new RegisterRequest(email, "synthetic-password-123")).user().id();
    }

    private boolean claimAfter(CountDownLatch start, String email) throws InterruptedException {
        start.await();
        try {
            authService.claimLegacyAccount(new LegacyClaimRequest(
                    email, "strong-password-123", "synthetic-concurrent-owner-pat"));
            return true;
        } catch (ApiException exception) {
            return false;
        }
    }

    private boolean connect(String token, long userId) {
        try {
            connectionService.connect(userId, token);
            return true;
        } catch (ApiException exception) {
            return false;
        }
    }

    @TestConfiguration
    static class FakeGitHubConfiguration {
        @Bean
        @Primary
        GitHubApiClient fakeGitHubApiClient() {
            return new GitHubApiClient(null) {
                @Override
                public GitHubUser authenticatedUser(String token) {
                    if (token.equals("synthetic-concurrent-owner-pat")) {
                        CountDownLatch barrier = CLAIM_BARRIER.get();
                        if (barrier != null) {
                            barrier.countDown();
                            try {
                                if (!barrier.await(5, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("Concurrent claim test did not reach both requests");
                                }
                            } catch (InterruptedException exception) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException("Concurrent claim test was interrupted", exception);
                            }
                        }
                    }
                    if (token.startsWith("synthetic-race-")) {
                        CountDownLatch barrier = CONNECTION_BARRIER.get();
                        if (barrier != null) {
                            barrier.countDown();
                            try {
                                if (!barrier.await(5, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("Concurrent connection test did not reach both requests");
                                }
                            } catch (InterruptedException exception) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException("Concurrent connection test was interrupted", exception);
                            }
                        }
                    }
                    if (token.contains("invalid")) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "github_token_invalid",
                                "GitHub did not accept the supplied token");
                    }
                    if (token.contains("other-account")) {
                        return new GitHubUser(502L, "someone-else");
                    }
                    if (token.contains("reassigned-owner")) {
                        return new GitHubUser(503L, "owner");
                    }
                    return new GitHubUser(501L, "owner");
                }

                @Override
                public GitHubRepository repository(String token, String owner, String name) {
                    return new GitHubRepository(902L, owner + "/" + name);
                }
            };
        }
    }
}
