package com.prince.codereview.review;

import java.util.List;

public record ReviewPublication(
        Long resultId,
        Long version,
        String reviewedHeadSha,
        Integer changedFileCount,
        String summaryText,
        int overallScore,
        int qualityScore,
        int securityScore,
        int maintainabilityScore,
        String repositoryFullName,
        Integer pullRequestNumber,
        Long githubUserId,
        String githubUsername,
        String encryptedPat,
        Long githubIssueCommentId,
        List<Finding> findings) {

    public ReviewPublication {
        findings = List.copyOf(findings);
    }

    @Override
    public String toString() {
        return "ReviewPublication{resultId=" + resultId + ", pullRequestNumber=" + pullRequestNumber + "}";
    }

    public record Finding(
            Long id,
            String filePath,
            Integer lineNumber,
            String severity,
            String source,
            String title,
            String message,
            boolean inlineEligible,
            Long githubReviewCommentId) {

        @Override
        public String toString() {
            return "Finding{id=" + id + ", filePath='[omitted]'}";
        }
    }
}
