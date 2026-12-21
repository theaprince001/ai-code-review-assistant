package com.prince.codereview.repository;

import com.prince.codereview.model.ReviewJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import com.prince.codereview.model.JobStatus;

public interface ReviewJobRepository extends JpaRepository<ReviewJob, Long> {

    Optional<ReviewJob> findByDeliveryId(String deliveryId);

    @Query("select count(j) from ReviewJob j where j.pullRequest.repository.user.id = :userId and j.status = :status")
    long countOwnedByStatus(@Param("userId") Long userId, @Param("status") JobStatus status);

    @Query(value = """
            select distinct job from ReviewJob job
            join fetch job.pullRequest pullRequest
            join fetch pullRequest.repository repository
            left join fetch job.reviewResult result
            where repository.user.id = :userId
              and (:repositoryId is null or repository.id = :repositoryId)
              and (:jobStatus is null or job.status = :jobStatus)
            """,
            countQuery = """
            select count(job) from ReviewJob job
            join job.pullRequest pullRequest
            join pullRequest.repository repository
            where repository.user.id = :userId
              and (:repositoryId is null or repository.id = :repositoryId)
              and (:jobStatus is null or job.status = :jobStatus)
            """)
    Page<ReviewJob> findOwnedHistory(@Param("userId") Long userId,
                                     @Param("repositoryId") Long repositoryId,
                                     @Param("jobStatus") JobStatus jobStatus,
                                     Pageable pageable);

    @Query("select count(job) from ReviewJob job where job.pullRequest.repository.id = :repositoryId and job.pullRequest.repository.user.id = :userId")
    long countOwnedForRepository(@Param("userId") Long userId, @Param("repositoryId") Long repositoryId);

    /** Locks the next PENDING job in a short transaction. */
    @Query(value = """
        SELECT j.* FROM review_jobs j
        JOIN pull_requests p ON p.id = j.pull_request_id
        JOIN repositories r ON r.id = p.repository_id
        JOIN users u ON u.id = r.user_id
        WHERE j.status = 'PENDING'
          AND r.active = TRUE
          AND u.encrypted_pat IS NOT NULL
          AND BTRIM(u.encrypted_pat) <> ''
        ORDER BY j.created_at ASC, j.id ASC
        FOR UPDATE OF j SKIP LOCKED
        LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewJob> findNextPendingJob();

    /**
     * Atomic idempotent insert — eliminates the check-then-insert race.
     * Returns 1 if inserted, 0 if delivery_id already existed.
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO review_jobs (pull_request_id, delivery_id, status, attempts, created_at, version)
        VALUES (:pullRequestId, :deliveryId, 'PENDING', 0, NOW(), 0)
        ON CONFLICT (delivery_id) DO NOTHING
        """, nativeQuery = true)
    int insertJobIfAbsent(@Param("pullRequestId") Long pullRequestId,
                          @Param("deliveryId") String deliveryId);

    /**
     * Recovery pass. Stale PROCESSING jobs go PENDING — unless attempts have
     * already hit the ceiling, in which case they go straight to FAILED.
     */
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE review_jobs
        SET status = CASE WHEN attempts >= :maxAttempts THEN 'FAILED' ELSE 'PENDING' END,
            locked_at = NULL,
            last_error = CASE
                WHEN attempts >= :maxAttempts
                    THEN 'Abandoned: exceeded max attempts (' || attempts || ')'
                ELSE last_error
            END,
            version = version + 1
        WHERE status = 'PROCESSING'
          AND locked_at < :timeout
        """, nativeQuery = true)
    int recoverStaleJobs(@Param("timeout") LocalDateTime timeout,
                         @Param("maxAttempts") int maxAttempts);
}
