package com.prince.codereview.review;

import java.util.List;

public record ReviewEngineResult(
        List<ReviewFinding> findings,
        int overallScore,
        int qualityScore,
        int securityScore,
        int maintainabilityScore,
        String summaryText,
        String risksText) {

    public ReviewEngineResult {
        findings = List.copyOf(findings);
    }
}
