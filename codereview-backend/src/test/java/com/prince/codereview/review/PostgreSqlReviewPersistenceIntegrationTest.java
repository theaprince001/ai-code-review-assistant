package com.prince.codereview.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prince.codereview.config.LegacyUserSchemaInitializer;
import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.PublicationStatus;
import com.prince.codereview.model.PullRequest;
import com.prince.codereview.model.Repository;
import com.prince.codereview.model.ReviewJob;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.PullRequestRepository;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import com.prince.codereview.repository.UserRepository;
import com.prince.codereview.webhook.WebhookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "REVIEW_POSTGRES_IT", matches = "true")
class PostgreSqlReviewPersistenceIntegrationTest {

    private static final String ISOLATED_TEST_DATABASE_URL =
            "jdbc:postgresql://127.0.0.1:55432/patchvane_review_s7";
    private static final String ISOLATED_TEST_DATABASE_USER = "patchvane_test";
    private static final String PULL_REQUEST_PAYLOAD = """
            {"number":12,"title":"PostgreSQL integration review",
             "user":{"login":"test-developer"},"head":{"ref":"feature/postgres-test"}}
            """;

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ReviewResultPersistenceService persistenceService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RepositoryRepository repositoryRepository;
    @Autowired
    private PullRequestRepository pullRequestRepository;
    @Autowired
    private ReviewJobRepository reviewJobRepository;
    @Autowired
    private ReviewResultRepository reviewResultRepository;
    @Autowired
    private ReviewCommentRepository reviewCommentRepository;
    @Autowired
    private ReviewPublicationStateService publicationStateService;
    @Autowired
    private WebhookService webhookService;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private LegacyUserSchemaInitializer legacyUserSchemaInitializer;

    @BeforeEach
    void clearTables() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            if (!ISOLATED_TEST_DATABASE_URL.equals(connection.getMetaData().getURL())
                    || !ISOLATED_TEST_DATABASE_USER.equals(connection.getMetaData().getUserName())) {
                throw new IllegalStateException(
                        "Refusing to clear tables outside the isolated PostgreSQL test database");
            }
        }
        reviewCommentRepository.deleteAll();
        reviewResultRepository.deleteAll();
        reviewJobRepository.deleteAll();
        pullRequestRepository.deleteAll();
        repositoryRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void applicationUsesPostgresqlAndSchemaUpdateIncludesSprintFourColumns() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
            assertThat(connection.getMetaData().getDatabaseProductVersion()).startsWith("16.");
        }

        Map<String, Object> pathColumn = reviewCommentColumn("file_path");
        assertThat(((Number) pathColumn.get("character_maximum_length")).intValue()).isEqualTo(1024);
        assertThat(reviewCommentColumn("title").get("is_nullable")).isEqualTo("YES");
        assertThat(reviewCommentColumn("category").get("is_nullable")).isEqualTo("YES");
        assertThat(reviewResultColumn("publication_status").get("is_nullable")).isEqualTo("YES");
        assertThat(reviewResultColumn("publication_version").get("is_nullable")).isEqualTo("NO");
        assertThat(reviewResultColumn("publication_version").get("column_default").toString()).contains("0");
        assertThat(reviewCommentPublicationColumn("inline_eligible").get("is_nullable")).isEqualTo("YES");
    }

    @Test
    void startupCompatibilityUpdateMakesLegacyGitHubFieldsNullableWithoutChangingRows() {
        User legacy = new User();
        legacy.setEmail("sprint5a-legacy-" + UUID.randomUUID() + "@example.test");
        legacy.setGithubUsername("legacy-sprint5a-" + UUID.randomUUID());
        legacy.setEncryptedPat("synthetic-legacy-ciphertext");
        legacy = userRepository.saveAndFlush(legacy);

        jdbcTemplate.execute("ALTER TABLE users ALTER COLUMN github_username SET NOT NULL");
        jdbcTemplate.execute("ALTER TABLE users ALTER COLUMN encrypted_pat SET NOT NULL");

        legacyUserSchemaInitializer.makeLegacyGitHubFieldsOptional();

        assertThat(userColumn("github_username").get("is_nullable")).isEqualTo("YES");
        assertThat(userColumn("encrypted_pat").get("is_nullable")).isEqualTo("YES");
        User preserved = userRepository.findById(legacy.getId()).orElseThrow();
        assertThat(preserved.getEmail()).isEqualTo(legacy.getEmail());
        assertThat(preserved.getGithubUsername()).isEqualTo(legacy.getGithubUsername());
        assertThat(preserved.getEncryptedPat()).isEqualTo("synthetic-legacy-ciphertext");

        User newAccount = new User();
        newAccount.setEmail("sprint5a-new-" + UUID.randomUUID() + "@example.test");
        newAccount.setEmailNormalized(newAccount.getEmail());
        newAccount.setPasswordHash("synthetic-password-hash");
        assertThat(userRepository.saveAndFlush(newAccount).getId()).isNotNull();
    }

    @Test
    void schemaUpdatePreservesLegacyRowsAndDoesNotClaimResultsWithoutAReviewedSha() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        Long resultId = reviewResultRepository.findByReviewJobId(job.getId()).orElseThrow().getId();
        jdbcTemplate.update("""
                UPDATE review_results
                SET publication_status = NULL, publication_attempts = NULL,
                    reviewed_head_sha = NULL
                WHERE id = ?
                """, resultId);

        var legacyResult = reviewResultRepository.findById(resultId).orElseThrow();

        assertThat(legacyResult.getSummaryText()).isEqualTo("Review scores from backend.");
        assertThat(legacyResult.getPublicationStatus()).isNull();
        assertThat(legacyResult.getReviewedHeadSha()).isNull();
        assertThat(legacyResult.getPublicationVersion()).isZero();

        jdbcTemplate.update("UPDATE review_results SET publication_status = 'PENDING' WHERE id = ?", resultId);
        assertThat(publicationStateService.claimNext()).isNull();
        assertThat(reviewResultRepository.findById(resultId).orElseThrow().getPublicationAttempts()).isNull();
    }

    @Test
    void publicationWaitsForAStableGitHubIdentityOnLegacyAccounts() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        Long ownerId = jdbcTemplate.queryForObject("""
                SELECT repository.user_id
                FROM repositories repository
                JOIN pull_requests pull_request ON pull_request.repository_id = repository.id
                WHERE pull_request.id = ?
                """, Long.class, job.getPullRequest().getId());
        User owner = userRepository.findById(ownerId).orElseThrow();
        owner.setGithubUserId(null);
        userRepository.saveAndFlush(owner);

        assertThat(publicationStateService.claimNext()).isNull();
        assertThat(reviewResultRepository.findByReviewJobId(job.getId()).orElseThrow().getPublicationStatus())
                .isEqualTo(PublicationStatus.PENDING);
    }

    @Test
    void publicationClaimAndProgressUseOptimisticVersionAndRetainPartialSuccess() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());

        ReviewPublication claimed = publicationStateService.claimNext();
        Long progressVersion = publicationStateService.recordProgress(
                claimed.resultId(), claimed.version(), 7001L, Map.of());

        assertThatThrownBy(() -> publicationStateService.recordProgress(
                claimed.resultId(), claimed.version(), null, Map.of()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        publicationStateService.markFailed(claimed.resultId(), progressVersion,
                "GitHub returned HTTP 422", false, false, null);

        var result = reviewResultRepository.findById(claimed.resultId()).orElseThrow();
        assertThat(result.getPublicationStatus()).isEqualTo(PublicationStatus.PARTIAL);
        assertThat(result.getGithubIssueCommentId()).isEqualTo(7001L);
        assertThat(reviewJobRepository.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void retryablePartialPublicationRetainsProgressAndCanBeClaimedAgain() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        ReviewPublication firstClaim = publicationStateService.claimNext();
        Long progressVersion = publicationStateService.recordProgress(
                firstClaim.resultId(), firstClaim.version(), 7101L, Map.of());

        publicationStateService.markFailed(firstClaim.resultId(), progressVersion,
                "GitHub request timed out", true, false, java.time.Duration.ZERO);

        ReviewPublication retry = publicationStateService.claimNext();
        assertThat(retry).isNotNull();
        assertThat(retry.githubIssueCommentId()).isEqualTo(7101L);
        assertThat(retry.version()).isGreaterThan(progressVersion);
        assertThat(reviewJobRepository.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void successfulPublicationPersistsSummaryAndInlineGitHubIds() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        ReviewPublication claimed = publicationStateService.claimNext();
        Long findingId = reviewCommentRepository.findByReviewResultId(claimed.resultId()).getFirst().getId();
        Long version = publicationStateService.recordProgress(
                claimed.resultId(), claimed.version(), 9001L, Map.of());
        version = publicationStateService.recordProgress(
                claimed.resultId(), version, null, Map.of(findingId, 9002L));

        publicationStateService.markPublished(claimed.resultId(), version);

        var result = reviewResultRepository.findById(claimed.resultId()).orElseThrow();
        var comment = reviewCommentRepository.findById(findingId).orElseThrow();
        assertThat(result.getPublicationStatus()).isEqualTo(PublicationStatus.PUBLISHED);
        assertThat(result.getGithubIssueCommentId()).isEqualTo(9001L);
        assertThat(result.getPublishedAt()).isNotNull();
        assertThat(comment.getGithubReviewCommentId()).isEqualTo(9002L);
        assertThat(reviewJobRepository.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void publicationClaimsAreDistinctAcrossConcurrentWorkers() throws Exception {
        ReviewJob firstJob = createProcessingJob(1);
        ReviewJob secondJob = createProcessingJob(1);
        persistenceService.persistAndComplete(firstJob.getId(), firstJob.getVersion(), reviewResult());
        persistenceService.persistAndComplete(secondJob.getId(), secondJob.getVersion(), reviewResult());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<ReviewPublication> first = executor.submit(() -> {
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Claim timed out");
                return publicationStateService.claimNext();
            });
            Future<ReviewPublication> second = executor.submit(() -> {
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Claim timed out");
                return publicationStateService.claimNext();
            });
            start.countDown();
            ReviewPublication firstClaim = first.get(10, TimeUnit.SECONDS);
            ReviewPublication secondClaim = second.get(10, TimeUnit.SECONDS);

            assertThat(firstClaim).isNotNull();
            assertThat(secondClaim).isNotNull();
            assertThat(secondClaim.resultId()).isNotEqualTo(firstClaim.resultId());
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void stalePublicationRecoveryInvalidatesTheOldWorkerVersion() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        ReviewPublication claimed = publicationStateService.claimNext();
        jdbcTemplate.update("UPDATE review_results SET publication_locked_at = ? WHERE id = ?",
                LocalDateTime.now().minusMinutes(11), claimed.resultId());

        assertThat(publicationStateService.recoverStalePublications()).isEqualTo(1);
        var result = reviewResultRepository.findById(claimed.resultId()).orElseThrow();

        assertThat(result.getPublicationStatus()).isEqualTo(PublicationStatus.PENDING);
        assertThat(result.getPublicationVersion()).isEqualTo(claimed.version() + 1);
        assertThatThrownBy(() -> publicationStateService.recordProgress(
                claimed.resultId(), claimed.version(), 8001L, Map.of()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void publicationRetryCeilingStopsAfterThreeAttemptsWithoutReopeningTheReviewJob() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        for (int attempt = 1; attempt <= 3; attempt++) {
            ReviewPublication claimed = publicationStateService.claimNext();
            assertThat(claimed).isNotNull();
            publicationStateService.markFailed(claimed.resultId(), claimed.version(),
                    "GitHub API timed out", true, false, null);
            jdbcTemplate.update("UPDATE review_results SET publication_next_attempt_at = ? WHERE id = ?",
                    LocalDateTime.now().minusSeconds(1), claimed.resultId());
        }

        var result = reviewResultRepository.findByReviewJobId(job.getId()).orElseThrow();
        assertThat(result.getPublicationAttempts()).isEqualTo(3);
        assertThat(result.getPublicationStatus()).isEqualTo(PublicationStatus.FAILED);
        assertThat(reviewJobRepository.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void postgresAcceptsNullableClassificationAndMaximumFilePathLength() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
        Long resultId = reviewResultRepository.findByReviewJobId(job.getId()).orElseThrow().getId();
        String maximumPath = "p".repeat(1024);

        int inserted = jdbcTemplate.update("""
                INSERT INTO review_comments
                    (review_result_id, file_path, line_number, severity, source, title, category, message, created_at)
                VALUES (?, ?, NULL, 'INFO', 'STATIC_ANALYSIS', NULL, NULL, 'legacy nullable classification', NOW())
                """, resultId, maximumPath);

        assertThat(inserted).isEqualTo(1);
        Map<String, Object> stored = jdbcTemplate.queryForMap(
                "SELECT length(file_path) AS path_length, title, category FROM review_comments "
                        + "WHERE review_result_id = ? AND title IS NULL", resultId);
        assertThat(((Number) stored.get("path_length")).intValue()).isEqualTo(1024);
        assertThat(stored.get("title")).isNull();
        assertThat(stored.get("category")).isNull();
    }

    @Test
    void webhookDeliveryInsertIsUniqueAndInitializesOptimisticVersion() throws Exception {
        PullRequestFixture fixture = createPullRequest();
        String deliveryId = "pg-delivery-" + UUID.randomUUID();
        JsonNode payload = objectMapper.readTree(PULL_REQUEST_PAYLOAD);

        WebhookService.Result first = webhookService.createJobIfAbsent(
                fixture.repositoryId(), deliveryId, payload);
        WebhookService.Result duplicate = webhookService.createJobIfAbsent(
                fixture.repositoryId(), deliveryId, payload);

        assertThat(first).isEqualTo(WebhookService.Result.CREATED);
        assertThat(duplicate).isEqualTo(WebhookService.Result.DUPLICATE);
        ReviewJob inserted = reviewJobRepository.findByDeliveryId(deliveryId).orElseThrow();
        assertThat(inserted.getVersion()).isZero();
        assertThat(reviewJobRepository.count()).isEqualTo(1);
    }

    @Test
    void concurrentWebhookDeliveriesCreateExactlyOneReviewJob() throws Exception {
        PullRequestFixture fixture = createPullRequest();
        String deliveryId = "pg-concurrent-" + UUID.randomUUID();
        JsonNode payload = objectMapper.readTree(PULL_REQUEST_PAYLOAD);
        int callers = 12;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(callers);
        List<Future<WebhookService.Result>> results = new ArrayList<>();

        try {
            for (int index = 0; index < callers; index++) {
                results.add(executor.submit(() -> {
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent webhook start timed out");
                    }
                    return webhookService.createJobIfAbsent(fixture.repositoryId(), deliveryId, payload);
                }));
            }
            start.countDown();
            List<WebhookService.Result> outcomes = new ArrayList<>();
            for (Future<WebhookService.Result> result : results) {
                outcomes.add(result.get(10, TimeUnit.SECONDS));
            }

            assertThat(outcomes.stream().filter(value -> value == WebhookService.Result.CREATED).count())
                    .isEqualTo(1);
            assertThat(outcomes.stream().filter(value -> value == WebhookService.Result.DUPLICATE).count())
                    .isEqualTo(callers - 1);
            assertThat(reviewJobRepository.findByDeliveryId(deliveryId)).isPresent();
            assertThat(reviewJobRepository.count()).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void concurrentClaimsSkipTheJobLockedByAnotherTransaction() throws Exception {
        PullRequestFixture fixture = createPullRequest();
        String firstDelivery = "pg-claim-a-" + UUID.randomUUID();
        String secondDelivery = "pg-claim-b-" + UUID.randomUUID();
        reviewJobRepository.insertJobIfAbsent(fixture.pullRequestId(), firstDelivery);
        reviewJobRepository.insertJobIfAbsent(fixture.pullRequestId(), secondDelivery);
        CountDownLatch firstLocked = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);

        try {
            Future<Long> firstClaim = executor.submit(() -> transactions.execute(status -> {
                Long id = reviewJobRepository.findNextPendingJob().orElseThrow().getId();
                firstLocked.countDown();
                try {
                    if (!releaseFirst.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out holding the first job claim");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("First job claim was interrupted", exception);
                }
                return id;
            }));

            assertThat(firstLocked.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Long> secondClaim = executor.submit(() -> transactions.execute(status ->
                    reviewJobRepository.findNextPendingJob().orElseThrow().getId()));
            Long secondId = secondClaim.get(10, TimeUnit.SECONDS);
            releaseFirst.countDown();
            Long firstId = firstClaim.get(5, TimeUnit.SECONDS);

            assertThat(secondId).isNotEqualTo(firstId);
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void staleRecoveryIncrementsVersionAndEnforcesRetryCeiling() {
        ReviewJob retryable = reviewJobRepository.saveAndFlush(createStaleProcessingJob(2));
        ReviewJob exhausted = reviewJobRepository.saveAndFlush(createStaleProcessingJob(3));
        Long staleClaimVersion = retryable.getVersion();
        LocalDateTime timeout = LocalDateTime.now().minusMinutes(10);

        int recovered = reviewJobRepository.recoverStaleJobs(timeout, 3);

        ReviewJob requeuedJob = reviewJobRepository.findById(retryable.getId()).orElseThrow();
        ReviewJob failedJob = reviewJobRepository.findById(exhausted.getId()).orElseThrow();
        assertThat(recovered).isEqualTo(2);
        assertThat(requeuedJob.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(requeuedJob.getLockedAt()).isNull();
        assertThat(requeuedJob.getVersion()).isEqualTo(staleClaimVersion + 1);
        assertThat(failedJob.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(failedJob.getVersion()).isEqualTo(exhausted.getVersion() + 1);

        assertThatThrownBy(() -> persistenceService.persistAndComplete(
                retryable.getId(), staleClaimVersion, reviewResult()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(reviewResultRepository.findByReviewJobId(retryable.getId())).isEmpty();
    }

    @Test
    void uniqueReviewResultConstraintRejectsASecondResultForTheSameJob() {
        ReviewJob job = createProcessingJob(1);
        persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO review_results
                    (review_job_id, overall_score, quality_score, security_score,
                     maintainability_score, summary_text, risks_text, created_at)
                VALUES (?, 1, 1, 1, 1, 'duplicate', 'duplicate', NOW())
                """, job.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(reviewResultRepository.findAll()).hasSize(1);
    }

    private Map<String, Object> reviewCommentColumn(String columnName) {
        return jdbcTemplate.queryForMap("""
                SELECT is_nullable, character_maximum_length
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = 'review_comments'
                  AND column_name = ?
                """, columnName);
    }

    private Map<String, Object> userColumn(String columnName) {
        return jdbcTemplate.queryForMap("""
                SELECT is_nullable
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = 'users'
                  AND column_name = ?
                """, columnName);
    }

    private Map<String, Object> reviewResultColumn(String columnName) {
        return jdbcTemplate.queryForMap("""
                SELECT is_nullable, column_default
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = 'review_results'
                  AND column_name = ?
                """, columnName);
    }

    private Map<String, Object> reviewCommentPublicationColumn(String columnName) {
        return jdbcTemplate.queryForMap("""
                SELECT is_nullable
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = 'review_comments'
                  AND column_name = ?
                """, columnName);
    }

    private PullRequestFixture createPullRequest() {
        String unique = UUID.randomUUID().toString();
        User user = new User();
        user.setGithubUsername("pg-user-" + unique);
        user.setGithubUserId(UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE);
        user.setEmail("pg-" + unique + "@example.invalid");
        user.setEncryptedPat("synthetic-encrypted-value");
        user = userRepository.saveAndFlush(user);

        Repository repository = new Repository();
        repository.setUser(user);
        repository.setGithubRepoId(UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE);
        repository.setFullName("pg-owner/project-" + unique);
        repository.setWebhookSecret("synthetic-webhook-secret");
        repository = repositoryRepository.saveAndFlush(repository);

        PullRequest pullRequest = new PullRequest();
        pullRequest.setRepository(repository);
        pullRequest.setGithubPrNumber(12);
        pullRequest.setTitle("PostgreSQL integration review");
        pullRequest.setAuthor("test-developer");
        pullRequest.setBranch("feature/postgres-test");
        pullRequest.setStatus("OPEN");
        pullRequest = pullRequestRepository.saveAndFlush(pullRequest);
        return new PullRequestFixture(repository.getId(), pullRequest.getId());
    }

    private ReviewJob createProcessingJob(int attempts) {
        PullRequestFixture fixture = createPullRequest();
        ReviewJob job = new ReviewJob();
        job.setPullRequest(pullRequestRepository.findById(fixture.pullRequestId()).orElseThrow());
        job.setDeliveryId("pg-processing-" + UUID.randomUUID());
        job.setStatus(JobStatus.PROCESSING);
        job.setAttempts(attempts);
        job.setVersion(0L);
        job.setLockedAt(LocalDateTime.now());
        job.setStartedAt(LocalDateTime.now());
        return reviewJobRepository.saveAndFlush(job);
    }

    private ReviewJob createStaleProcessingJob(int attempts) {
        ReviewJob job = createProcessingJob(attempts);
        job.setLockedAt(LocalDateTime.now().minusHours(1));
        return reviewJobRepository.saveAndFlush(job);
    }

    private ReviewEngineResult reviewResult() {
        ReviewFinding finding = new ReviewFinding(
                "src/Main.java",
                12,
                ReviewFinding.Severity.HIGH,
                "Validate query input",
                "Untrusted input reaches the query.",
                ReviewFinding.Source.BOTH,
                ReviewFinding.Category.SECURITY);
        return new ReviewEngineResult(
                "a".repeat(40), 1, List.of(finding), 90, 85, 85, 100,
                "Review scores from backend.", "HIGH risk at src/Main.java:12.",
                java.util.Set.of(new ReviewEngineResult.FindingLocation("src/Main.java", 12)));
    }

    private record PullRequestFixture(Long repositoryId, Long pullRequestId) {
    }
}
