package com.prince.codereview.review;

import java.util.List;
import java.util.Set;

public record ReviewEngineResult(
        String reviewedHeadSha,
        int changedFileCount,
        List<ReviewFinding> findings,
        int overallScore,
        int qualityScore,
        int securityScore,
        int maintainabilityScore,
        String summaryText,
        String risksText,
        Set<FindingLocation> inlineLocations) {

    public ReviewEngineResult(
            List<ReviewFinding> findings,
            int overallScore,
            int qualityScore,
            int securityScore,
            int maintainabilityScore,
            String summaryText,
            String risksText) {
        this(null, 0, findings, overallScore, qualityScore, securityScore,
                maintainabilityScore, summaryText, risksText, Set.of());
    }

    public ReviewEngineResult {
        findings = List.copyOf(findings);
        inlineLocations = Set.copyOf(inlineLocations);
    }

    public boolean hasInlineLocation(ReviewFinding finding) {
        return finding.lineNumber() != null
                && inlineLocations.contains(new FindingLocation(finding.filePath(), finding.lineNumber()));
    }

    public record FindingLocation(String filePath, int lineNumber) {
    }
}
