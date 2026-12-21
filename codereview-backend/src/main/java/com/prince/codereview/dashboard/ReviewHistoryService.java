package com.prince.codereview.dashboard;

import com.prince.codereview.api.PageResponse;
import com.prince.codereview.common.ApiException;
import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.ReviewJob;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReviewHistoryService {

    private final ReviewJobRepository reviewJobRepository;
    private final RepositoryRepository repositoryRepository;

    public ReviewHistoryService(ReviewJobRepository reviewJobRepository, RepositoryRepository repositoryRepository) {
        this.reviewJobRepository = reviewJobRepository;
        this.repositoryRepository = repositoryRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<ReviewHistoryItem> list(long userId, Long repositoryId, String status,
                                                int page, int size, String sort) {
        validatePage(page, size);
        if (repositoryId != null && !repositoryRepository.existsByIdAndUserId(repositoryId, userId)) {
            throw notFound();
        }
        JobStatus jobStatus = parseStatus(status);
        var results = reviewJobRepository.findOwnedHistory(userId, repositoryId, jobStatus,
                PageRequest.of(page, size, parseSort(sort)));
        return PageResponse.from(results, this::toItem);
    }

    private ReviewHistoryItem toItem(ReviewJob job) {
        ReviewResult result = job.getReviewResult();
        return new ReviewHistoryItem(
                job.getId(), result == null ? null : result.getId(),
                job.getPullRequest().getRepository().getFullName(), job.getPullRequest().getGithubPrNumber(),
                job.getPullRequest().getTitle(), result == null ? null : result.getReviewedHeadSha(),
                result == null ? null : result.getOverallScore(), result == null ? null : result.getQualityScore(),
                result == null ? null : result.getSecurityScore(), result == null ? null : result.getMaintainabilityScore(),
                job.getStatus().name(), result == null || result.getPublicationStatus() == null
                    ? null : result.getPublicationStatus().name(),
                job.getCreatedAt(), job.getCompletedAt());
    }

    private JobStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return JobStatus.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_status", "The review status filter is invalid");
        }
    }

    private void validatePage(int page, int size) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_pagination",
                    "Page must be nonnegative and size must be 1 to 100");
        }
    }

    private Sort parseSort(String sort) {
        return switch (sort == null ? "" : sort.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "createdat,desc" -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
            case "createdat,asc" -> Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_sort",
                    "Sort must be createdAt,desc or createdAt,asc");
        };
    }

    private ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "The requested resource was not found");
    }
}
