package com.prince.codereview.review;

import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ReviewPipelineService {

    private final GitHubDiffService gitHubDiffService;
    private final SemgrepStaticAnalysisService staticAnalysisService;
    private final AIReviewService aiReviewService;

    public ReviewPipelineService(
            GitHubDiffService gitHubDiffService,
            SemgrepStaticAnalysisService staticAnalysisService,
            AIReviewService aiReviewService) {
        this.gitHubDiffService = gitHubDiffService;
        this.staticAnalysisService = staticAnalysisService;
        this.aiReviewService = aiReviewService;
    }

    public ReviewPipelineResult review(String repositoryFullName, int pullRequestNumber) {
        List<ChangedFile> changedFiles = gitHubDiffService.extractDiff(repositoryFullName, pullRequestNumber);
        if (changedFiles.isEmpty()) {
            return new ReviewPipelineResult(List.of(), List.of(), List.of());
        }
        List<ReviewFinding> staticFindings = staticAnalysisService.analyze(changedFiles);
        List<ReviewFinding> aiFindings = aiReviewService.review(changedFiles);
        return new ReviewPipelineResult(changedFiles, staticFindings, aiFindings);
    }
}
