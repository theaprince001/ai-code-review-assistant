package com.prince.codereview.review;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ReviewResultPersistenceIntegrationTest {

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
    void persistsScoresFindingsAndCompletionState() {
        ReviewJob job = createProcessingJob();
        job.setLastError("previous retry failure");
        job = reviewJobRepository.saveAndFlush(job);
        ReviewEngineResult result = reviewResult();

        persistenceService.persistAndComplete(job.getId(), job.getVersion(), result);

        ReviewJob completedJob = reviewJobRepository.findById(job.getId()).orElseThrow();
        var persistedResult = reviewResultRepository.findByReviewJobId(job.getId()).orElseThrow();
        var persistedComments = reviewCommentRepository.findByReviewResultId(persistedResult.getId());
        assertThat(completedJob.getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(completedJob.getCompletedAt()).isNotNull();
        assertThat(completedJob.getLockedAt()).isNull();
        assertThat(completedJob.getLastError()).isNull();
        assertThat(persistedResult.getOverallScore()).isEqualTo(90);
        assertThat(persistedResult.getQualityScore()).isEqualTo(85);
        assertThat(persistedResult.getSecurityScore()).isEqualTo(85);
        assertThat(persistedResult.getMaintainabilityScore()).isEqualTo(100);
        assertThat(persistedResult.getSummaryText()).contains("scores from backend");
        assertThat(persistedResult.getCreatedAt()).isNotNull();
        assertThat(persistedComments).singleElement().satisfies(comment -> {
            assertThat(comment.getFilePath()).isEqualTo("src/Main.java");
            assertThat(comment.getLineNumber()).isEqualTo(12);
            assertThat(comment.getSeverity()).isEqualTo("HIGH");
            assertThat(comment.getSource()).isEqualTo("BOTH");
            assertThat(comment.getCategory()).isEqualTo("SECURITY");
            assertThat(comment.getTitle()).isEqualTo("Validate query input");
            assertThat(comment.getMessage()).isEqualTo("Untrusted input reaches the query.");
            assertThat(comment.getInlineEligible()).isTrue();
        });
        assertThat(persistedResult.getReviewedHeadSha()).isEqualTo("a".repeat(40));
        assertThat(persistedResult.getPublicationStatus()).isEqualTo(com.prince.codereview.model.PublicationStatus.PENDING);
    }

    @Test
    void rollsBackResultFindingsAndCompletionTogether() {
        ReviewJob job = reviewJobRepository.saveAndFlush(createProcessingJob());
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            persistenceService.persistAndComplete(job.getId(), job.getVersion(), reviewResult());
            throw new IllegalStateException("force transaction rollback");
        })).isInstanceOf(IllegalStateException.class)
                .hasMessage("force transaction rollback");

        ReviewJob unchangedJob = reviewJobRepository.findById(job.getId()).orElseThrow();
        assertThat(unchangedJob.getStatus()).isEqualTo(JobStatus.PROCESSING);
        assertThat(unchangedJob.getCompletedAt()).isNull();
        assertThat(reviewResultRepository.findByReviewJobId(job.getId())).isEmpty();
        assertThat(reviewCommentRepository.count()).isZero();
    }

    @Test
    void rejectsStaleWorkerBeforeWritingAnyReviewData() {
        ReviewJob job = reviewJobRepository.saveAndFlush(createProcessingJob());
        Long claimedVersion = job.getVersion();
        job.setStatus(JobStatus.PENDING);
        reviewJobRepository.saveAndFlush(job);

        assertThatThrownBy(() -> persistenceService.persistAndComplete(
                job.getId(), claimedVersion, reviewResult()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(reviewJobRepository.findById(job.getId()).orElseThrow().getStatus())
                .isEqualTo(JobStatus.PENDING);
        assertThat(reviewResultRepository.findByReviewJobId(job.getId())).isEmpty();
        assertThat(reviewCommentRepository.count()).isZero();
    }

    @Test
    void databasePersistenceFailureRollsBackReviewAndJobCompletion() {
        ReviewJob job = reviewJobRepository.saveAndFlush(createProcessingJob());
        ReviewFinding tooLongFinding = new ReviewFinding(
                "src/Main.java",
                12,
                ReviewFinding.Severity.HIGH,
                "Invalid long finding",
                "x".repeat(2001),
                ReviewFinding.Source.AI,
                ReviewFinding.Category.CODE_QUALITY);
        ReviewEngineResult invalidReview = new ReviewEngineResult(
                List.of(tooLongFinding), 85, 85, 100, 100,
                "Summary", "Risks");

        assertThatThrownBy(() -> persistenceService.persistAndComplete(
                job.getId(), job.getVersion(), invalidReview))
                .isInstanceOf(DataIntegrityViolationException.class);

        ReviewJob unchangedJob = reviewJobRepository.findById(job.getId()).orElseThrow();
        assertThat(unchangedJob.getStatus()).isEqualTo(JobStatus.PROCESSING);
        assertThat(unchangedJob.getCompletedAt()).isNull();
        assertThat(reviewResultRepository.findByReviewJobId(job.getId())).isEmpty();
        assertThat(reviewCommentRepository.count()).isZero();
    }

    private ReviewJob createProcessingJob() {
        User user = new User();
        user.setGithubUsername("test-user-" + UUID.randomUUID());
        user.setEmail("test@example.invalid");
        user.setEncryptedPat("encrypted-test-value");
        user = userRepository.saveAndFlush(user);

        Repository repository = new Repository();
        repository.setUser(user);
        repository.setGithubRepoId(System.nanoTime());
        repository.setFullName("test-owner/project-" + UUID.randomUUID());
        repository.setWebhookSecret("test-webhook-value");
        repository = repositoryRepository.saveAndFlush(repository);

        PullRequest pullRequest = new PullRequest();
        pullRequest.setRepository(repository);
        pullRequest.setGithubPrNumber(12);
        pullRequest.setTitle("Test review");
        pullRequest.setAuthor("test-user");
        pullRequest.setBranch("feature/test");
        pullRequest.setStatus("OPEN");
        pullRequest = pullRequestRepository.saveAndFlush(pullRequest);

        ReviewJob job = new ReviewJob();
        job.setPullRequest(pullRequest);
        job.setDeliveryId(UUID.randomUUID().toString());
        job.setStatus(JobStatus.PROCESSING);
        job.setAttempts(1);
        job.setVersion(0L);
        job.setLockedAt(java.time.LocalDateTime.now());
        job.setStartedAt(java.time.LocalDateTime.now());
        return job;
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
}
