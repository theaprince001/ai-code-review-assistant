package com.prince.codereview.review;

public class ReviewIntegrationException extends RuntimeException {
    public ReviewIntegrationException(String message) {
        super(message);
    }

    public ReviewIntegrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
