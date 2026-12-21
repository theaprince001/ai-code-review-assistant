package com.prince.codereview.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ConnectGitHubRequest(@NotBlank @Size(max = 512) String token) {

    @Override
    public String toString() {
        return "ConnectGitHubRequest{token='[omitted]'}";
    }
}
