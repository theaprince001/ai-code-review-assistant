package com.prince.codereview.auth;

public record GitHubConnectionResponse(boolean connected, Long githubUserId, String githubUsername) {
}
