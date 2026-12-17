package com.prince.codereview.review;

import java.util.List;

public record ReviewPipelineResult(
        List<ChangedFile> changedFiles,
        List<ReviewFinding> staticFindings,
        List<ReviewFinding> aiFindings) {

    public ReviewPipelineResult {
        changedFiles = List.copyOf(changedFiles);
        staticFindings = List.copyOf(staticFindings);
        aiFindings = List.copyOf(aiFindings);
    }
}
