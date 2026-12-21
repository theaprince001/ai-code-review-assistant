package com.prince.codereview.review;

import java.util.List;

public record ReviewPipelineResult(
        String reviewedHeadSha,
        List<ChangedFile> changedFiles,
        List<ReviewFinding> staticFindings,
        List<ReviewFinding> aiFindings) {

    public ReviewPipelineResult(
            List<ChangedFile> changedFiles,
            List<ReviewFinding> staticFindings,
            List<ReviewFinding> aiFindings) {
        this(null, changedFiles, staticFindings, aiFindings);
    }

    public ReviewPipelineResult {
        changedFiles = List.copyOf(changedFiles);
        staticFindings = List.copyOf(staticFindings);
        aiFindings = List.copyOf(aiFindings);
    }
}
