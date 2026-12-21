package com.prince.codereview.dashboard;

import java.time.LocalDateTime;

public record ReviewHistoryItem(Long jobId, Long reviewId, String repositoryName,
                                Integer pullRequestNumber, String pullRequestTitle,
                                String reviewedCommitSha, Integer overallScore, Integer qualityScore,
                                Integer securityScore, Integer maintainabilityScore,
                                String processingStatus, String publicationStatus,
                                LocalDateTime createdAt, LocalDateTime completedAt) {
}
