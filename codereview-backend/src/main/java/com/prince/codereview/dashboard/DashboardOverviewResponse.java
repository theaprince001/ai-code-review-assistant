package com.prince.codereview.dashboard;

import java.util.List;
import java.util.Map;

public record DashboardOverviewResponse(long connectedRepositories, long activeRepositories,
                                        long inactiveRepositories, long completedReviews,
                                        long pendingReviews, long processingReviews, long failedReviews,
                                        Map<String, Long> findingsBySeverity,
                                        ReviewScoreStatistics scoreStatistics,
                                        List<ReviewScorePoint> scoreTrend,
                                        List<ReviewHistoryItem> recentActivity) {
}
