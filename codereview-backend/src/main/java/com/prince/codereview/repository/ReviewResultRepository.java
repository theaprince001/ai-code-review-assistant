package com.prince.codereview.repository;

import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.model.JobStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    @Query("""
            select result from ReviewResult result
            join fetch result.reviewJob job
            join fetch job.pullRequest pullRequest
            join fetch pullRequest.repository repository
            where result.id = :resultId and repository.user.id = :userId
            """)
    Optional<ReviewResult> findOwnedDetail(@Param("resultId") Long resultId, @Param("userId") Long userId);

    @Query("select count(result) from ReviewResult result where result.reviewJob.pullRequest.repository.user.id = :userId")
    long countOwned(@Param("userId") Long userId);

    @Query(value = """
            select result from ReviewResult result
            join fetch result.reviewJob job
            join fetch job.pullRequest pullRequest
            join fetch pullRequest.repository repository
            where repository.user.id = :userId
            """,
            countQuery = """
            select count(result) from ReviewResult result
            join result.reviewJob job
            join job.pullRequest pullRequest
            join pullRequest.repository repository
            where repository.user.id = :userId
            """)
    Page<ReviewResult> findRecentOwned(@Param("userId") Long userId, Pageable pageable);

    @Query("select count(result) from ReviewResult result where result.reviewJob.pullRequest.repository.id = :repositoryId and result.reviewJob.pullRequest.repository.user.id = :userId")
    long countOwnedForRepository(@Param("userId") Long userId, @Param("repositoryId") Long repositoryId);

    @Query("""
            select avg(result.overallScore), avg(result.qualityScore), avg(result.securityScore), avg(result.maintainabilityScore)
            from ReviewResult result where result.reviewJob.pullRequest.repository.user.id = :userId
            """)
    Object[] averageScoresOwned(@Param("userId") Long userId);

    @Query(value = """
        SELECT result.id FROM review_results result
        JOIN review_jobs job ON job.id = result.review_job_id
        JOIN pull_requests pull_request ON pull_request.id = job.pull_request_id
        JOIN repositories repository ON repository.id = pull_request.repository_id
        JOIN users account ON account.id = repository.user_id
        WHERE result.publication_status = 'PENDING'
          AND result.reviewed_head_sha IS NOT NULL
          AND BTRIM(result.reviewed_head_sha) <> ''
          AND (result.publication_next_attempt_at IS NULL OR result.publication_next_attempt_at <= :now)
          AND repository.active = TRUE
          AND account.github_user_id IS NOT NULL
          AND account.encrypted_pat IS NOT NULL
          AND BTRIM(account.encrypted_pat) <> ''
        ORDER BY result.created_at ASC, result.id ASC
        FOR UPDATE OF result SKIP LOCKED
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
