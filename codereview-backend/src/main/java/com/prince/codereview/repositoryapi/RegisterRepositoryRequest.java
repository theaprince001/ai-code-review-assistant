package com.prince.codereview.repositoryapi;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRepositoryRequest(
        @NotBlank @Size(max = 255) @Pattern(regexp = "[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+") String fullName) {
}
