package com.prince.codereview.job;

import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.ReviewJob;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.review.ReviewEngineResult;
import com.prince.codereview.review.ReviewEngineService;
import com.prince.codereview.review.ReviewPipelineResult;
import com.prince.codereview.review.ReviewPipelineService;
import com.prince.codereview.review.ReviewResultPersistenceService;
import com.prince.codereview.review.GitHubPatEncryptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "review.worker.enabled", havingValue = "true", matchIfMissing = true)
public class ReviewJobWorker {

    private static final int MAX_ATTEMPTS = 3;
    private static final Duration STALE_LOCK_TIMEOUT = Duration.ofMinutes(10);

    private final ReviewJobRepository reviewJobRepository;
    private final TransactionTemplate transactionTemplate;
    private final ReviewPipelineService reviewPipelineService;
    private final ReviewEngineService reviewEngineService;
    private final ReviewResultPersistenceService reviewResultPersistenceService;
    private final GitHubPatEncryptionService patEncryptionService;

    @Scheduled(fixedDelay = 10_000)
    public void processNextJob() {
        ClaimedJob claimedJob = claimNextJob();
        if (claimedJob == null) return;

        try {
            ReviewPipelineResult pipelineResult = reviewPipelineService.review(
                    claimedJob.repositoryFullName(), claimedJob.pullRequestNumber(),
                    patEncryptionService.decrypt(claimedJob.encryptedPat()));
            ReviewEngineResult result = reviewEngineService.evaluate(pipelineResult);
            reviewResultPersistenceService.persistAndComplete(
                    claimedJob.job().getId(), claimedJob.job().getVersion(), result);
            log.info("Job {} completed: {} changed files, {} static findings, {} AI findings",
                    claimedJob.job().getId(), pipelineResult.changedFiles().size(),
                    pipelineResult.staticFindings().size(), pipelineResult.aiFindings().size());
        } catch (OptimisticLockingFailureException e) {
            log.warn("Job {} was reclaimed by recovery while we were processing it — "
                    + "discarding our result to avoid clobbering the new worker's outcome", claimedJob.job().getId());
        } catch (Exception e) {
            log.error("Job {} failed on attempt {} ({}): {}", claimedJob.job().getId(),
                    claimedJob.job().getAttempts(), e.getClass().getSimpleName(), e.getMessage());
            markFailedOrRetry(claimedJob.job(), e.getMessage());
        }
    }

    // ---- Transaction 1: claim (short, commits immediately) ----
    private ClaimedJob claimNextJob() {
        return transactionTemplate.execute(status -> {
            Optional<ReviewJob> opt = reviewJobRepository.findNextPendingJob();
            if (opt.isEmpty()) return null;

            ReviewJob job = opt.get();
            job.setStatus(JobStatus.PROCESSING);
            job.setLockedAt(LocalDateTime.now());
            job.setStartedAt(LocalDateTime.now());
            job.setAttempts(job.getAttempts() + 1);
            ReviewJob saved = reviewJobRepository.save(job);
            String repositoryFullName = job.getPullRequest().getRepository().getFullName();
            Integer pullRequestNumber = job.getPullRequest().getGithubPrNumber();
            String encryptedPat = job.getPullRequest().getRepository().getUser().getEncryptedPat();

            log.info("Claimed job {} (attempt {}/{})",
                    saved.getId(), saved.getAttempts(), MAX_ATTEMPTS);
            return new ClaimedJob(saved, repositoryFullName, pullRequestNumber, encryptedPat);
        });
    }

    // ---- Transaction 2b: fail or requeue ----
    private void markFailedOrRetry(ReviewJob job, String error) {
        try {
            transactionTemplate.executeWithoutResult(status -> {
                job.setLockedAt(null);
                job.setLastError(error == null ? "unknown"
                        : error.substring(0, Math.min(error.length(), 4000)));

                if (job.getAttempts() >= MAX_ATTEMPTS) {
                    job.setStatus(JobStatus.FAILED);
                    log.warn("Job {} exceeded max attempts, marked FAILED", job.getId());
                } else {
                    job.setStatus(JobStatus.PENDING);
                    log.info("Job {} requeued (attempt {}/{})",
                            job.getId(), job.getAttempts(), MAX_ATTEMPTS);
                }
                reviewJobRepository.save(job);
            });
        } catch (OptimisticLockingFailureException e) {
            log.warn("Job {} was reclaimed by recovery — skipping retry/FAILED update; "
                    + "the new worker owns the outcome", job.getId());
        }
    }

    // ---- Recovery pass ----
    @Scheduled(fixedDelay = 60_000)
    public void recoverStaleJobs() {
        LocalDateTime timeout = LocalDateTime.now().minus(STALE_LOCK_TIMEOUT);
        Integer recovered = transactionTemplate.execute(status ->
                reviewJobRepository.recoverStaleJobs(timeout, MAX_ATTEMPTS));
        if (recovered != null && recovered > 0) {
            log.warn("Recovery pass reset {} stale PROCESSING jobs", recovered);
        }
    }

    private record ClaimedJob(ReviewJob job, String repositoryFullName, Integer pullRequestNumber,
                              String encryptedPat) {
    }
}
