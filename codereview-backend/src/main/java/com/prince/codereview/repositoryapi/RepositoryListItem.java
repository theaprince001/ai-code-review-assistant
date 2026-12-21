package com.prince.codereview.repositoryapi;

import java.time.LocalDateTime;

public record RepositoryListItem(Long id, Long githubRepositoryId, String fullName,
                                 boolean active, LocalDateTime createdAt) {
}
