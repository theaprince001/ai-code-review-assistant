package com.prince.codereview.dashboard;

import com.prince.codereview.common.ApiException;
import com.prince.codereview.model.ReviewComment;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ReviewDetailService {

    private final ReviewResultRepository reviewResultRepository;
    private final ReviewCommentRepository reviewCommentRepository;

    public ReviewDetailService(ReviewResultRepository reviewResultRepository,
                               ReviewCommentRepository reviewCommentRepository) {
        this.reviewResultRepository = reviewResultRepository;
        this.reviewCommentRepository = reviewCommentRepository;
    }

    @Transactional(readOnly = true)
    public ReviewDetailResponse get(long userId, long reviewId) {
        ReviewResult result = reviewResultRepository.findOwnedDetail(reviewId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found",
                        "The requested resource was not found"));
        var job = result.getReviewJob();
        var pullRequest = job.getPullRequest();
        List<ReviewComment> comments = reviewCommentRepository.findOwnedByResultId(reviewId, userId);
        Map<String, List<ReviewDetailResponse.Finding>> grouped = new LinkedHashMap<>();
        for (ReviewComment comment : comments) {
            grouped.computeIfAbsent(comment.getFilePath(), ignored -> new ArrayList<>()).add(
                    new ReviewDetailResponse.Finding(comment.getId(), comment.getTitle(), comment.getMessage(),
                            comment.getSeverity(), comment.getCategory(), comment.getSource(), comment.getLineNumber()));
        }
        List<ReviewDetailResponse.FileFindings> files = grouped.entrySet().stream()
                .map(entry -> new ReviewDetailResponse.FileFindings(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
        return new ReviewDetailResponse(result.getId(), job.getId(), pullRequest.getRepository().getFullName(),
                pullRequest.getGithubPrNumber(), pullRequest.getTitle(), result.getReviewedHeadSha(),
                result.getSummaryText(), result.getRisksText(), result.getQualityScore(), result.getSecurityScore(),
                result.getMaintainabilityScore(), result.getOverallScore(), job.getStatus().name(),
                result.getPublicationStatus() == null ? null : result.getPublicationStatus().name(),
                result.getPublicationAttempts(), result.getCreatedAt(), job.getCompletedAt(), result.getPublishedAt(), files);
    }
}
