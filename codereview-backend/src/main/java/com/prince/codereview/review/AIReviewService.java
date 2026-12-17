package com.prince.codereview.review;

import java.util.List;

public interface AIReviewService {
    List<ReviewFinding> review(List<ChangedFile> changedFiles);
}
