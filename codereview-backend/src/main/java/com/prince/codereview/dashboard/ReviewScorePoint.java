package com.prince.codereview.dashboard;

import java.time.LocalDateTime;

public record ReviewScorePoint(Long reviewId, LocalDateTime completedAt, int overallScore,
                               int qualityScore, int securityScore, int maintainabilityScore) {
}
