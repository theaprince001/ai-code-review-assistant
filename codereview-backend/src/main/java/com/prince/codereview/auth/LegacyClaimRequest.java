package com.prince.codereview.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LegacyClaimRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 12, max = 72) String password,
        @NotBlank @Size(max = 512) String githubPat) {

    @Override
    public String toString() {
        return "LegacyClaimRequest{email='[omitted]', password='[omitted]', githubPat='[omitted]'}";
    }
}
