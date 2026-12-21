package com.prince.codereview.repository;

import com.prince.codereview.model.ReviewResult;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ReviewResultRepository extends JpaRepository<ReviewResult, Long> {
    Optional<ReviewResult> findByReviewJobId(Long reviewJobId);

    boolean existsByReviewJobId(Long reviewJobId);
}
