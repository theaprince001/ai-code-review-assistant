package com.prince.codereview.review;

import java.util.List;

public record PullRequestDiff(String headSha, List<ChangedFile> changedFiles) {
    public PullRequestDiff {
        changedFiles = List.copyOf(changedFiles);
    }
}
