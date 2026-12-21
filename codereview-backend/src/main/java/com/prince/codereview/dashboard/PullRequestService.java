package com.prince.codereview.dashboard;

import com.prince.codereview.api.PageResponse;
import com.prince.codereview.common.ApiException;
import com.prince.codereview.repository.PullRequestRepository;
import com.prince.codereview.repository.RepositoryRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PullRequestService {

    private final PullRequestRepository pullRequestRepository;
    private final RepositoryRepository repositoryRepository;

    public PullRequestService(PullRequestRepository pullRequestRepository, RepositoryRepository repositoryRepository) {
        this.pullRequestRepository = pullRequestRepository;
        this.repositoryRepository = repositoryRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<PullRequestResponse> list(long userId, long repositoryId, int page, int size, String sort) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_pagination",
                    "Page must be nonnegative and size must be 1 to 100");
        }
        if (!repositoryRepository.existsByIdAndUserId(repositoryId, userId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "The requested resource was not found");
        }
        Sort ordering = switch (sort == null ? "" : sort.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "createdat,desc" -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
            case "createdat,asc" -> Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_sort",
                    "Sort must be createdAt,desc or createdAt,asc");
        };
        var results = pullRequestRepository.findOwnedByRepository(repositoryId, userId,
                PageRequest.of(page, size, ordering));
        return PageResponse.from(results, pullRequest -> new PullRequestResponse(pullRequest.getId(),
                pullRequest.getGithubPrNumber(), pullRequest.getTitle(), pullRequest.getAuthor(),
                pullRequest.getBranch(), pullRequest.getStatus(), pullRequest.getCreatedAt()));
    }
}
