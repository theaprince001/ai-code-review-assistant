package com.prince.codereview.dashboard;

import com.prince.codereview.common.ApiException;
import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.PullRequest;
import com.prince.codereview.model.Repository;
import com.prince.codereview.model.ReviewComment;
import com.prince.codereview.model.ReviewJob;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.PullRequestRepository;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import com.prince.codereview.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class DashboardOwnershipIntegrationTest {

    @Autowired private DashboardService dashboardService;
    @Autowired private ReviewHistoryService historyService;
    @Autowired private ReviewDetailService detailService;
    @Autowired private PullRequestService pullRequestService;
    @Autowired private UserRepository userRepository;
    @Autowired private RepositoryRepository repositoryRepository;
    @Autowired private PullRequestRepository pullRequestRepository;
    @Autowired private ReviewJobRepository reviewJobRepository;
    @Autowired private ReviewResultRepository reviewResultRepository;
    @Autowired private ReviewCommentRepository reviewCommentRepository;

    @Test
    void dashboardAndPaginatedHistoryAggregateOnlyOwnedData() {
        User owner = user("dashboard-owner");
        User other = user("dashboard-other");
        Repository active = repository(owner, "acme/active", true);
        repository(owner, "acme/inactive", false);
        Repository foreign = repository(other, "other/private", true);

        ReviewJob completed = job(pullRequest(active, 11), "dashboard-completed", JobStatus.COMPLETED);
        ReviewResult result = result(completed, 81, 88, 72, 83, null, "reviewed-sha-11");
        finding(result, "src/Example.java", "HIGH", "Possible null dereference");
        ReviewJob laterCompleted = job(pullRequest(active, 13), "dashboard-later-completed", JobStatus.COMPLETED);
        ReviewResult laterResult = result(laterCompleted, 83, 84, 82, 83, null, "reviewed-sha-13");
        job(pullRequest(active, 12), "dashboard-pending", JobStatus.PENDING);

        ReviewJob foreignCompleted = job(pullRequest(foreign, 21), "foreign-completed", JobStatus.COMPLETED);
        ReviewResult foreignResult = result(foreignCompleted, 10, 10, 10, 10, null, "foreign-sha");
        finding(foreignResult, "secret.txt", "CRITICAL", "Foreign finding");

        Object[] averages = reviewResultRepository.averageScoresOwned(owner.getId());
        DashboardOverviewResponse overview = dashboardService.overview(owner.getId());
        assertThat(overview.connectedRepositories()).isEqualTo(2);
        assertThat(overview.activeRepositories()).isEqualTo(1);
        assertThat(overview.inactiveRepositories()).isEqualTo(1);
        assertThat(overview.completedReviews()).isEqualTo(2);
        assertThat(overview.pendingReviews()).isEqualTo(1);
        assertThat(overview.processingReviews()).isZero();
        assertThat(overview.failedReviews()).isZero();
        assertThat(overview.findingsBySeverity()).containsEntry("HIGH", 1L).containsEntry("CRITICAL", 0L);
        assertThat(overview.scoreStatistics().averageOverall()).as("Raw score aggregates: "
                + java.util.Arrays.deepToString(averages)).isEqualTo(82.0);
        assertThat(overview.scoreTrend()).extracting(ReviewScorePoint::reviewId)
                .containsExactly(result.getId(), laterResult.getId());

        var firstPage = historyService.list(owner.getId(), active.getId(), null, 0, 1, "createdAt,desc");
        assertThat(firstPage.totalItems()).isEqualTo(3);
        assertThat(firstPage.items()).hasSize(1);
        assertThat(historyService.list(owner.getId(), active.getId(), "COMPLETED", 0, 10, "createdAt,desc")
                .items()).extracting(ReviewHistoryItem::reviewedCommitSha)
                .containsExactlyInAnyOrder("reviewed-sha-11", "reviewed-sha-13");
    }

    @Test
    void reviewDetailsFindingsAndPullRequestsRejectCrossUserAccess() {
        User owner = user("detail-owner");
        User other = user("detail-other");
        Repository ownerRepository = repository(owner, "acme/details", true);
        Repository otherRepository = repository(other, "other/details", true);
        ReviewJob job = job(pullRequest(ownerRepository, 31), "detail-review", JobStatus.COMPLETED);
        ReviewResult result = result(job, 70, 71, 72, 67, null, "detail-sha");
        finding(result, "src/a.java", "MEDIUM", "First finding");
        finding(result, "src/a.java", "LOW", "Second finding");

        ReviewDetailResponse detail = detailService.get(owner.getId(), result.getId());
        assertThat(detail.reviewedCommitSha()).isEqualTo("detail-sha");
        assertThat(detail.publicationStatus()).isNull();
        assertThat(detail.findingsByFile()).singleElement().satisfies(file -> {
            assertThat(file.filePath()).isEqualTo("src/a.java");
            assertThat(file.findings()).hasSize(2);
        });
        assertThat(pullRequestService.list(owner.getId(), ownerRepository.getId(), 0, 10, "createdAt,desc")
                .items()).singleElement().satisfies(pr -> assertThat(pr.number()).isEqualTo(31));

        assertThatThrownBy(() -> detailService.get(other.getId(), result.getId()))
                .isInstanceOf(ApiException.class).hasMessage("The requested resource was not found");
        assertThatThrownBy(() -> pullRequestService.list(other.getId(), ownerRepository.getId(), 0, 10, "createdAt,desc"))
                .isInstanceOf(ApiException.class).hasMessage("The requested resource was not found");
        assertThatThrownBy(() -> historyService.list(other.getId(), ownerRepository.getId(), null, 0, 10, "createdAt,desc"))
                .isInstanceOf(ApiException.class).hasMessage("The requested resource was not found");
        assertThat(pullRequestService.list(other.getId(), otherRepository.getId(), 0, 10, "createdAt,desc")
                .items()).isEmpty();
    }

    @Test
    void invalidHistoryFiltersAndPaginationAreRejected() {
        User user = user("dashboard-input");
        assertThatThrownBy(() -> historyService.list(user.getId(), null, "UNKNOWN", 0, 10, "createdAt,desc"))
                .isInstanceOf(ApiException.class).hasMessage("The review status filter is invalid");
        assertThatThrownBy(() -> historyService.list(user.getId(), null, null, 0, 101, "createdAt,desc"))
                .isInstanceOf(ApiException.class).hasMessage("Page must be nonnegative and size must be 1 to 100");
        assertThatThrownBy(() -> historyService.list(user.getId(), null, null, 0, 10, "id,desc"))
                .isInstanceOf(ApiException.class).hasMessage("Sort must be createdAt,desc or createdAt,asc");
    }

    private User user(String prefix) {
        String email = prefix + "-" + UUID.randomUUID() + "@example.test";
        User user = new User();
        user.setEmail(email);
        user.setEmailNormalized(email);
        user.setPasswordHash("$2a$10$synthetic-test-hash");
        return userRepository.saveAndFlush(user);
    }

    private Repository repository(User user, String name, boolean active) {
        Repository repository = new Repository();
        repository.setUser(user);
        repository.setGithubRepoId(Math.abs(UUID.randomUUID().getMostSignificantBits()));
        repository.setFullName(name + "-" + UUID.randomUUID().toString().substring(0, 8));
        repository.setWebhookSecret("synthetic-webhook-secret");
        repository.setActive(active);
        return repositoryRepository.saveAndFlush(repository);
    }

    private PullRequest pullRequest(Repository repository, int number) {
        PullRequest pullRequest = new PullRequest();
        pullRequest.setRepository(repository);
        pullRequest.setGithubPrNumber(number);
        pullRequest.setTitle("Review " + number);
        pullRequest.setAuthor("synthetic-author");
        pullRequest.setBranch("feature/" + number);
        pullRequest.setStatus("open");
        return pullRequestRepository.saveAndFlush(pullRequest);
    }

    private ReviewJob job(PullRequest pullRequest, String delivery, JobStatus status) {
        ReviewJob job = new ReviewJob();
        job.setPullRequest(pullRequest);
        job.setDeliveryId(delivery + "-" + UUID.randomUUID());
        job.setStatus(status);
        job.setVersion(0L);
        return reviewJobRepository.saveAndFlush(job);
    }

    private ReviewResult result(ReviewJob job, int overall, int quality, int security, int maintainability,
                                String publicationStatus, String sha) {
        ReviewResult result = new ReviewResult();
        result.setReviewJob(job);
        result.setOverallScore(overall);
        result.setQualityScore(quality);
        result.setSecurityScore(security);
        result.setMaintainabilityScore(maintainability);
        result.setSummaryText("Synthetic review summary");
        result.setRisksText("Synthetic risk summary");
        result.setReviewedHeadSha(sha);
        result.setPublicationAttempts(0);
        result.setPublicationVersion(0L);
        if (publicationStatus != null) {
            result.setPublicationStatus(com.prince.codereview.model.PublicationStatus.valueOf(publicationStatus));
        }
        return reviewResultRepository.saveAndFlush(result);
    }

    private void finding(ReviewResult result, String path, String severity, String message) {
        ReviewComment comment = new ReviewComment();
        comment.setReviewResult(result);
        comment.setFilePath(path);
        comment.setSeverity(severity);
        comment.setSource("AI");
        comment.setMessage(message);
        reviewCommentRepository.saveAndFlush(comment);
    }
}
