package com.prince.codereview.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        int maxBuckets,
        int registrationLimit,
        Duration registrationWindow,
        int loginLimit,
        Duration loginWindow,
        int apiLimit,
        Duration apiWindow,
        int credentialLimit,
        Duration credentialWindow) {

    public RateLimitProperties {
        if (maxBuckets < 1 || registrationLimit < 1 || loginLimit < 1 || apiLimit < 1 || credentialLimit < 1
                || registrationWindow == null || registrationWindow.isZero() || registrationWindow.isNegative()
                || loginWindow == null || loginWindow.isZero() || loginWindow.isNegative()
                || apiWindow == null || apiWindow.isZero() || apiWindow.isNegative()
                || credentialWindow == null || credentialWindow.isZero() || credentialWindow.isNegative()) {
            throw new IllegalArgumentException("Rate limit capacities and windows must be positive");
        }
    }
}
