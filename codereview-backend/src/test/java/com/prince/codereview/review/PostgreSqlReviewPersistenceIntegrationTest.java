package com.prince.codereview.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prince.codereview.model.JobStatus;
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
    private WebhookService webhookService;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void clearTables() {
        reviewCommentRepository.deleteAll();
        reviewResultRepository.deleteAll();
        reviewJobRepository.deleteAll();
        pullRequestRepository.deleteAll();
        repositoryRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void applicationUsesPostgresqlAndSchemaUpdateIncludesSprintThreeColumns() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
            assertThat(connection.getMetaData().getDatabaseProductVersion()).startsWith("16.");
        }

        Map<String, Object> pathColumn = reviewCommentColumn("file_path");
        assertThat(((Number) pathColumn.get("character_maximum_length")).intValue()).isEqualTo(1024);
        assertThat(reviewCommentColumn("title").get("is_nullable")).isEqualTo("YES");
        assertThat(reviewCommentColumn("category").get("is_nullable")).isEqualTo("YES");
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

    private PullRequestFixture createPullRequest() {
        String unique = UUID.randomUUID().toString();
        User user = new User();
        user.setGithubUsername("pg-user-" + unique);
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
                List.of(finding), 90, 85, 85, 100,
                "Review scores from backend.", "HIGH risk at src/Main.java:12.");
    }

    private record PullRequestFixture(Long repositoryId, Long pullRequestId) {
    }
}
