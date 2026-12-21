package com.prince.codereview.repositoryapi;

import jakarta.validation.constraints.NotNull;

public record ActivationRequest(@NotNull Boolean active) {
}
