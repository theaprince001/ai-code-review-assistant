package com.prince.codereview.job;

import com.prince.codereview.review.GitHubFeedbackException;
import com.prince.codereview.review.GitHubFeedbackPublisher;
import com.prince.codereview.review.GitHubFeedbackSession;
import com.prince.codereview.review.ReviewPublication;
import com.prince.codereview.review.ReviewPublicationStateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "review.feedback.enabled", havingValue = "true", matchIfMissing = true)
public class GitHubFeedbackWorker {

    private final ReviewPublicationStateService stateService;
    private final GitHubFeedbackPublisher publisher;

    @Scheduled(fixedDelay = 10_000)
    public void publishNextReview() {
        ReviewPublication review = stateService.claimNext();
        if (review == null) {
            return;
        }

        Long version = review.version();
        try {
            if (stateService.releaseIfUnavailable(review.resultId(), version, review.encryptedPat())) {
                return;
            }
            GitHubFeedbackSession session = publisher.openSession(review);
            Long issueCommentId = publisher.publishSummary(session, review);
            version = stateService.recordProgress(review.resultId(), version, issueCommentId, Map.of());

            Map<Long, Long> inlineCommentIds = publisher.publishInlineComments(session, review);
            version = stateService.recordProgress(review.resultId(), version, null, inlineCommentIds);
            publisher.verifyCurrentRevision(session, review);
            stateService.markPublished(review.resultId(), version);
            log.info("GitHub feedback published for review result {}", review.resultId());
        } catch (GitHubFeedbackException exception) {
            markFailure(review, version, exception.getMessage(),
                    exception.retryable(), exception.superseded(), exception.retryAfter());
        } catch (ObjectOptimisticLockingFailureException exception) {
            log.warn("Feedback publication for result {} lost ownership to a newer attempt", review.resultId());
        } catch (Exception exception) {
            markFailure(review, version, "Unexpected GitHub feedback publication error", true, false, null);
        }
    }

    @Scheduled(fixedDelay = 60_000)
    public void recoverStalePublications() {
        int recovered = stateService.recoverStalePublications();
        if (recovered > 0) {
            log.warn("Recovered {} stale GitHub feedback publication(s)", recovered);
        }
    }

    private void markFailure(ReviewPublication review, Long version, String safeMessage,
                             boolean retryable, boolean superseded, java.time.Duration retryAfter) {
        try {
            stateService.markFailed(review.resultId(), version, safeMessage, retryable, superseded, retryAfter);
            log.warn("GitHub feedback for result {} ended with status {}", review.resultId(),
                    superseded ? "SUPERSEDED" : retryable ? "RETRYABLE_FAILURE" : "PERMANENT_FAILURE");
        } catch (ObjectOptimisticLockingFailureException exception) {
            log.warn("Feedback publication for result {} lost ownership before failure state was recorded",
                    review.resultId());
        } catch (Exception exception) {
            log.error("Could not persist feedback publication state for result {}", review.resultId());
        }
    }
}
