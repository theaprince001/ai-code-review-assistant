package com.prince.codereview.review;

public final class GitHubFeedbackSession {

    private final String token;
    private final GitHubFeedbackPublisher.RepositoryCoordinates repository;
    private final Integer pullRequestNumber;
    private final String githubUsername;

    GitHubFeedbackSession(String token, GitHubFeedbackPublisher.RepositoryCoordinates repository,
                          Integer pullRequestNumber, String githubUsername) {
        this.token = token;
        this.repository = repository;
        this.pullRequestNumber = pullRequestNumber;
        this.githubUsername = githubUsername;
    }

    String token() {
        return token;
    }

    GitHubFeedbackPublisher.RepositoryCoordinates repository() {
        return repository;
    }

    Integer pullRequestNumber() {
        return pullRequestNumber;
    }

    String githubUsername() {
        return githubUsername;
    }

    @Override
    public String toString() {
        return "GitHubFeedbackSession{pullRequestNumber=" + pullRequestNumber + "}";
    }
}
