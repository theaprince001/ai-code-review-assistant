package com.prince.codereview.review;

import com.prince.codereview.model.PublicationStatus;
import com.prince.codereview.model.ReviewComment;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ReviewPublicationStateService {

    private static final int MAX_ATTEMPTS = 3;
    private static final Duration STALE_LOCK_TIMEOUT = Duration.ofMinutes(10);

    private final ReviewResultRepository reviewResultRepository;
    private final ReviewCommentRepository reviewCommentRepository;

    @Transactional
    public ReviewPublication claimNext() {
        Long resultId = reviewResultRepository.findNextPublicationId(LocalDateTime.now()).orElse(null);
        if (resultId == null) {
            return null;
        }

        ReviewResult result = reviewResultRepository.findById(resultId)
                .orElseThrow(() -> new IllegalStateException("Review result disappeared while claiming publication"));
        result.setPublicationStatus(PublicationStatus.PROCESSING);
        result.setPublicationAttempts((result.getPublicationAttempts() == null ? 0 : result.getPublicationAttempts()) + 1);
        result.setPublicationLockedAt(LocalDateTime.now());
        result.setPublicationNextAttemptAt(null);
        result = reviewResultRepository.saveAndFlush(result);

        var job = result.getReviewJob();
        var pullRequest = job.getPullRequest();
        var repository = pullRequest.getRepository();
        var user = repository.getUser();
        List<ReviewPublication.Finding> findings = reviewCommentRepository
                .findByReviewResultId(result.getId()).stream()
                .map(this::toFinding)
                .toList();
        return new ReviewPublication(
                result.getId(), result.getPublicationVersion(), result.getReviewedHeadSha(),
                result.getChangedFileCount(), result.getSummaryText(), result.getOverallScore(),
                result.getQualityScore(), result.getSecurityScore(), result.getMaintainabilityScore(),
                repository.getFullName(), pullRequest.getGithubPrNumber(), user.getGithubUserId(), user.getGithubUsername(),
                user.getEncryptedPat(), result.getGithubIssueCommentId(), findings);
    }

    @Transactional
    public boolean releaseIfUnavailable(Long resultId, Long expectedVersion, String claimedEncryptedPat) {
        ReviewResult result = getOwnedProcessingResult(resultId, expectedVersion);
        var repository = result.getReviewJob().getPullRequest().getRepository();
        String currentPat = repository.getUser().getEncryptedPat();
        if (repository.isActive() && currentPat != null && !currentPat.isBlank()
                && currentPat.equals(claimedEncryptedPat)) {
            return false;
        }
        result.setPublicationStatus(PublicationStatus.PENDING);
        result.setPublicationAttempts(Math.max(0, result.getPublicationAttempts() - 1));
        result.setPublicationLockedAt(null);
        result.setPublicationNextAttemptAt(null);
        reviewResultRepository.saveAndFlush(result);
        return true;
    }

    @Transactional
    public Long recordProgress(Long resultId, Long expectedVersion, Long issueCommentId,
                               Map<Long, Long> reviewCommentIds) {
        ReviewResult result = getOwnedProcessingResult(resultId, expectedVersion);
        if (issueCommentId != null) {
            result.setGithubIssueCommentId(issueCommentId);
        }
        if (reviewCommentIds != null && !reviewCommentIds.isEmpty()) {
            List<ReviewComment> comments = reviewCommentRepository.findByReviewResultId(resultId);
            for (ReviewComment comment : comments) {
                Long commentId = reviewCommentIds.get(comment.getId());
                if (commentId != null) {
                    comment.setGithubReviewCommentId(commentId);
                }
            }
            reviewCommentRepository.saveAll(comments);
        }
        return reviewResultRepository.saveAndFlush(result).getPublicationVersion();
    }

    @Transactional
    public void markPublished(Long resultId, Long expectedVersion) {
        ReviewResult result = getOwnedProcessingResult(resultId, expectedVersion);
        result.setPublicationStatus(PublicationStatus.PUBLISHED);
        result.setPublicationLockedAt(null);
        result.setPublicationNextAttemptAt(null);
        result.setPublicationError(null);
        result.setPublishedAt(LocalDateTime.now());
        reviewResultRepository.save(result);
    }

    @Transactional
    public void markFailed(Long resultId, Long expectedVersion, String safeError,
                           boolean retryable, boolean superseded, Duration retryAfter) {
        ReviewResult result = getOwnedProcessingResult(resultId, expectedVersion);
        result.setPublicationLockedAt(null);
        result.setPublicationError(truncate(safeError, 1000));
        if (superseded) {
            result.setPublicationStatus(PublicationStatus.SUPERSEDED);
            result.setPublicationNextAttemptAt(null);
        } else if (retryable && result.getPublicationAttempts() < MAX_ATTEMPTS) {
            result.setPublicationStatus(PublicationStatus.PENDING);
            result.setPublicationNextAttemptAt(LocalDateTime.now().plus(
                    retryAfter == null ? backoff(result.getPublicationAttempts()) : retryAfter));
        } else {
            result.setPublicationStatus(hasPublishedFeedback(result)
                    ? PublicationStatus.PARTIAL : PublicationStatus.FAILED);
            result.setPublicationNextAttemptAt(null);
        }
        reviewResultRepository.save(result);
    }

    @Transactional
    public int recoverStalePublications() {
        return reviewResultRepository.recoverStalePublications(
                LocalDateTime.now().minus(STALE_LOCK_TIMEOUT), MAX_ATTEMPTS);
    }

    private ReviewResult getOwnedProcessingResult(Long resultId, Long expectedVersion) {
        ReviewResult result = reviewResultRepository.findById(resultId)
                .orElseThrow(() -> new IllegalStateException("Review result no longer exists"));
        if (result.getPublicationStatus() != PublicationStatus.PROCESSING
                || !Objects.equals(result.getPublicationVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(ReviewResult.class, resultId);
        }
        return result;
    }

    private ReviewPublication.Finding toFinding(ReviewComment comment) {
        return new ReviewPublication.Finding(
                comment.getId(), comment.getFilePath(), comment.getLineNumber(), comment.getSeverity(),
                comment.getSource(), comment.getTitle(), comment.getMessage(),
                Boolean.TRUE.equals(comment.getInlineEligible()), comment.getGithubReviewCommentId());
    }

    private boolean hasPublishedFeedback(ReviewResult result) {
        return result.getGithubIssueCommentId() != null
                || reviewCommentRepository.findByReviewResultId(result.getId()).stream()
                .anyMatch(comment -> comment.getGithubReviewCommentId() != null);
    }

    private Duration backoff(int attempts) {
        long seconds = Math.min(1800, 30L << Math.max(0, attempts - 1));
        return Duration.ofSeconds(seconds);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return "GitHub feedback publication failed";
        }
        return value.substring(0, Math.min(value.length(), maxLength));
    }
}
