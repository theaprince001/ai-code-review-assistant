package com.prince.codereview.repositoryapi;

import java.time.LocalDateTime;

public record RepositoryRegistrationResponse(
        Long id,
        Long githubRepositoryId,
        String fullName,
        boolean active,
        LocalDateTime createdAt,
        String webhookSecret) {

    @Override
    public String toString() {
        return "RepositoryRegistrationResponse{id=" + id + ", fullName='" + fullName
                + "', webhookSecret='[omitted]'}";
    }
}
