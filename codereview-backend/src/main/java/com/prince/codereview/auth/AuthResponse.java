package com.prince.codereview.auth;

public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresInSeconds,
        UserProfileResponse user) {

    @Override
    public String toString() {
        return "AuthResponse{accessToken='[omitted]', tokenType='" + tokenType
                + "', expiresInSeconds=" + expiresInSeconds + ", user=" + user + "}";
    }
}
