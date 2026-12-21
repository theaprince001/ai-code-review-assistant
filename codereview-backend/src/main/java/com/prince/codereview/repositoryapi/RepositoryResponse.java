package com.prince.codereview.repositoryapi;

import java.time.LocalDateTime;

public record RepositoryResponse(
        Long id,
        Long githubRepositoryId,
        String fullName,
        boolean active,
        LocalDateTime createdAt,
        long pullRequestCount,
        long reviewCount) {
}
