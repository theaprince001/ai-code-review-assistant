package com.prince.codereview.dashboard;

import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class DashboardService {

    private static final List<String> SEVERITIES = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO");
    private final RepositoryRepository repositoryRepository;
    private final ReviewJobRepository reviewJobRepository;
    private final ReviewResultRepository reviewResultRepository;
    private final ReviewCommentRepository reviewCommentRepository;
    private final ReviewHistoryService reviewHistoryService;

    public DashboardService(RepositoryRepository repositoryRepository,
                            ReviewJobRepository reviewJobRepository,
                            ReviewResultRepository reviewResultRepository,
                            ReviewCommentRepository reviewCommentRepository,
                            ReviewHistoryService reviewHistoryService) {
        this.repositoryRepository = repositoryRepository;
        this.reviewJobRepository = reviewJobRepository;
        this.reviewResultRepository = reviewResultRepository;
        this.reviewCommentRepository = reviewCommentRepository;
        this.reviewHistoryService = reviewHistoryService;
    }

    @Transactional(readOnly = true)
    public DashboardOverviewResponse overview(long userId) {
        Map<String, Long> severities = new LinkedHashMap<>();
        SEVERITIES.forEach(severity -> severities.put(severity, 0L));
        for (Object[] row : reviewCommentRepository.countOwnedBySeverity(userId)) {
            if (row[0] instanceof String severity) {
                severities.put(severity, ((Number) row[1]).longValue());
            }
        }
        Object[] averages = reviewResultRepository.averageScoresOwned(userId);
        ReviewScoreStatistics statistics = new ReviewScoreStatistics(
                average(averages, 0), average(averages, 1), average(averages, 2), average(averages, 3));
        List<ReviewHistoryItem> recent = reviewHistoryService.list(userId, null, null, 0, 10, "createdAt,desc").items();
        List<ReviewScorePoint> trend = new ArrayList<>(reviewResultRepository.findRecentOwned(userId,
                        PageRequest.of(0, 10, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))))
                .stream()
                .map(this::toScorePoint)
                .toList());
        // Query newest-first to keep the limit bounded, then return chart points chronologically.
        Collections.reverse(trend);
        return new DashboardOverviewResponse(
                repositoryRepository.countByUserId(userId), repositoryRepository.countByUserIdAndActiveTrue(userId),
                repositoryRepository.countByUserIdAndActiveFalse(userId), reviewResultRepository.countOwned(userId),
                reviewJobRepository.countOwnedByStatus(userId, JobStatus.PENDING),
                reviewJobRepository.countOwnedByStatus(userId, JobStatus.PROCESSING),
                reviewJobRepository.countOwnedByStatus(userId, JobStatus.FAILED),
                Map.copyOf(severities), statistics, trend, recent);
    }

    private double average(Object[] values, int index) {
        if (values != null && values.length == 1 && values[0] instanceof Object[] row) {
            values = row;
        }
        if (values == null || values.length <= index || !(values[index] instanceof Number number)) {
            return 0;
        }
        return number.doubleValue();
    }

    private ReviewScorePoint toScorePoint(ReviewResult result) {
        return new ReviewScorePoint(result.getId(), result.getCreatedAt(), result.getOverallScore(),
                result.getQualityScore(), result.getSecurityScore(), result.getMaintainabilityScore());
    }
}
