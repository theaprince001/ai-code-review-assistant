package com.prince.codereview.review;

import java.time.Duration;

public class GitHubFeedbackException extends RuntimeException {

    private final boolean retryable;
    private final boolean superseded;
    private final Duration retryAfter;

    public GitHubFeedbackException(String message, boolean retryable, boolean superseded, Duration retryAfter) {
        super(message);
        this.retryable = retryable;
        this.superseded = superseded;
        this.retryAfter = retryAfter;
    }

    public boolean retryable() {
        return retryable;
    }

    public boolean superseded() {
        return superseded;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
