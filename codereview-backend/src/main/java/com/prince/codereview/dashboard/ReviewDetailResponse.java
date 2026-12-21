package com.prince.codereview.dashboard;

import java.time.LocalDateTime;
import java.util.List;

public record ReviewDetailResponse(Long reviewId, Long jobId, String repositoryName,
                                   Integer pullRequestNumber, String pullRequestTitle,
                                   String reviewedCommitSha, String summary, String riskSummary,
                                   int qualityScore, int securityScore, int maintainabilityScore,
                                   int overallScore, String processingStatus, String publicationStatus,
                                   Integer publicationAttempts, LocalDateTime createdAt,
                                   LocalDateTime completedAt, LocalDateTime publishedAt,
                                   List<FileFindings> findingsByFile) {

    public record FileFindings(String filePath, List<Finding> findings) {
    }

    public record Finding(Long id, String title, String description, String severity,
                          String category, String source, Integer lineNumber) {
    }
}
