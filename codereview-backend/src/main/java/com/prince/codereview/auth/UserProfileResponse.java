package com.prince.codereview.auth;

import java.time.LocalDateTime;

public record UserProfileResponse(
        Long id,
        String email,
        LocalDateTime createdAt,
        boolean githubConnected,
        String githubUsername) {
}
