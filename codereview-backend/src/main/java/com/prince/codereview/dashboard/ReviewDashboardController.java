package com.prince.codereview.dashboard;

import com.prince.codereview.api.PageResponse;
import com.prince.codereview.security.CurrentUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
public class ReviewDashboardController {

    private final ReviewHistoryService reviewHistoryService;
    private final ReviewDetailService reviewDetailService;
    private final PullRequestService pullRequestService;
    private final DashboardService dashboardService;
    private final CurrentUser currentUser;

    public ReviewDashboardController(ReviewHistoryService reviewHistoryService,
                                     ReviewDetailService reviewDetailService,
                                     PullRequestService pullRequestService,
                                     DashboardService dashboardService,
                                     CurrentUser currentUser) {
        this.reviewHistoryService = reviewHistoryService;
        this.reviewDetailService = reviewDetailService;
        this.pullRequestService = pullRequestService;
        this.dashboardService = dashboardService;
        this.currentUser = currentUser;
    }

    @GetMapping("/api/dashboard/overview")
    public DashboardOverviewResponse overview(@AuthenticationPrincipal Jwt jwt) {
        return dashboardService.overview(currentUser.id(jwt));
    }

    @GetMapping("/api/reviews")
    public PageResponse<ReviewHistoryItem> reviewHistory(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long repositoryId,
            @RequestParam(required = false) @Size(max = 20) String status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        return reviewHistoryService.list(currentUser.id(jwt), repositoryId, status, page, size, sort);
    }

    @GetMapping("/api/repositories/{repositoryId}/reviews")
    public PageResponse<ReviewHistoryItem> repositoryReviewHistory(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long repositoryId,
            @RequestParam(required = false) @Size(max = 20) String status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        return reviewHistoryService.list(currentUser.id(jwt), repositoryId, status, page, size, sort);
    }

    @GetMapping("/api/repositories/{repositoryId}/pull-requests")
    public PageResponse<PullRequestResponse> pullRequests(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long repositoryId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        return pullRequestService.list(currentUser.id(jwt), repositoryId, page, size, sort);
    }

    @GetMapping("/api/reviews/{reviewId}")
    public ReviewDetailResponse reviewDetails(@AuthenticationPrincipal Jwt jwt, @PathVariable long reviewId) {
        return reviewDetailService.get(currentUser.id(jwt), reviewId);
    }
}
