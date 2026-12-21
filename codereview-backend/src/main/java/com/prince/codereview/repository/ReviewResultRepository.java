package com.prince.codereview.repository;

import com.prince.codereview.model.ReviewResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

public interface ReviewResultRepository extends JpaRepository<ReviewResult, Long> {
    Optional<ReviewResult> findByReviewJobId(Long reviewJobId);

    boolean existsByReviewJobId(Long reviewJobId);

    @Query(value = """
        SELECT id FROM review_results
        WHERE publication_status = 'PENDING'
          AND reviewed_head_sha IS NOT NULL
          AND BTRIM(reviewed_head_sha) <> ''
          AND (publication_next_attempt_at IS NULL OR publication_next_attempt_at <= :now)
        ORDER BY created_at ASC
        FOR UPDATE SKIP LOCKED
        LIMIT 1
        """, nativeQuery = true)
    Optional<Long> findNextPublicationId(@Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query(value = """
        UPDATE review_results AS result
        SET publication_status = CASE
                WHEN COALESCE(result.publication_attempts, 0) >= :maxAttempts THEN
                    CASE WHEN result.github_issue_comment_id IS NOT NULL OR EXISTS (
                        SELECT 1 FROM review_comments AS comment
                        WHERE comment.review_result_id = result.id
                          AND comment.github_review_comment_id IS NOT NULL
                    ) THEN 'PARTIAL' ELSE 'FAILED' END
                ELSE 'PENDING'
            END,
            publication_locked_at = NULL,
            publication_next_attempt_at = NULL,
            publication_error = CASE
                WHEN COALESCE(result.publication_attempts, 0) >= :maxAttempts
                    THEN 'Abandoned: publication retry limit reached'
                ELSE result.publication_error
            END,
            publication_version = COALESCE(result.publication_version, 0) + 1
        WHERE result.publication_status = 'PROCESSING'
          AND result.publication_locked_at < :timeout
        """, nativeQuery = true)
    int recoverStalePublications(@Param("timeout") LocalDateTime timeout,
                                 @Param("maxAttempts") int maxAttempts);
}
