package com.prince.codereview.review;

import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.PublicationStatus;
import com.prince.codereview.model.ReviewComment;
import com.prince.codereview.model.ReviewJob;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ReviewResultPersistenceService {

    private final ReviewJobRepository reviewJobRepository;
    private final ReviewResultRepository reviewResultRepository;
    private final ReviewCommentRepository reviewCommentRepository;

    @Transactional
    public void persistAndComplete(Long jobId, Long claimedVersion, ReviewEngineResult review) {
        if (review == null) {
            throw new IllegalArgumentException("Review result is required");
        }
        ReviewJob job = reviewJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalStateException("Review job no longer exists"));
        if (job.getStatus() != JobStatus.PROCESSING || !Objects.equals(job.getVersion(), claimedVersion)) {
            throw new ObjectOptimisticLockingFailureException(ReviewJob.class, jobId);
        }
        if (reviewResultRepository.existsByReviewJobId(jobId)) {
            throw new IllegalStateException("Review result already exists for this job");
        }

        ReviewResult result = new ReviewResult();
        result.setReviewJob(job);
        result.setOverallScore(review.overallScore());
        result.setQualityScore(review.qualityScore());
        result.setSecurityScore(review.securityScore());
        result.setMaintainabilityScore(review.maintainabilityScore());
        result.setSummaryText(review.summaryText());
        result.setRisksText(review.risksText());
        result.setReviewedHeadSha(review.reviewedHeadSha());
        result.setChangedFileCount(review.changedFileCount());
        result.setPublicationAttempts(0);
        result.setPublicationVersion(0L);
        if (review.reviewedHeadSha() == null || review.reviewedHeadSha().isBlank()) {
            result.setPublicationStatus(PublicationStatus.FAILED);
            result.setPublicationError("Reviewed commit SHA is unavailable; feedback cannot be published");
        } else {
            result.setPublicationStatus(PublicationStatus.PENDING);
        }
        ReviewResult savedResult = reviewResultRepository.save(result);
        job.setReviewResult(savedResult);

        List<ReviewComment> comments = review.findings().stream()
                .map(finding -> toComment(savedResult, finding, review))
                .toList();
        reviewCommentRepository.saveAll(comments);

        job.setStatus(JobStatus.COMPLETED);
        job.setCompletedAt(LocalDateTime.now());
        job.setLockedAt(null);
        job.setLastError(null);
        reviewJobRepository.save(job);
    }

    private ReviewComment toComment(ReviewResult result, ReviewFinding finding, ReviewEngineResult review) {
        ReviewComment comment = new ReviewComment();
        comment.setReviewResult(result);
        comment.setFilePath(finding.filePath());
        comment.setLineNumber(finding.lineNumber());
        comment.setSeverity(finding.severity().name());
        comment.setSource(finding.source().name());
        comment.setTitle(finding.title());
        comment.setCategory(finding.category().name());
        comment.setMessage(finding.description());
        comment.setInlineEligible(review.hasInlineLocation(finding));
        return comment;
    }
}
