package com.prince.codereview.security;

import io.github.bucket4j.Bucket;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final long FULL_MAP_RETRY_NANOS = Duration.ofMinutes(1).toNanos();
    private final ConcurrentHashMap<String, BucketEntry> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanupMillis = new AtomicLong();
    private final RateLimitProperties properties;
    private final long entryTtlMillis;

    public RateLimitInterceptor(RateLimitProperties properties) {
        this.properties = properties;
        this.entryTtlMillis = Math.max(properties.registrationWindow().toMillis(),
                Math.max(properties.loginWindow().toMillis(),
                        Math.max(properties.apiWindow().toMillis(), properties.credentialWindow().toMillis()))) * 2;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String path = request.getRequestURI();
        String method = request.getMethod();
        String remoteAddress = request.getRemoteAddr();
        if ("POST".equals(method) && ("/api/auth/register".equals(path) || "/api/auth/legacy-claim".equals(path))) {
            return allow(response, "registration:ip:" + remoteAddress,
                    properties.registrationLimit(), properties.registrationWindow());
        }
        if ("POST".equals(method) && "/api/auth/login".equals(path)) {
            return allow(response, "login:ip:" + remoteAddress,
                    properties.loginLimit(), properties.loginWindow());
        }
        if (path.equals("/api/health") || path.startsWith("/api/webhooks/")) {
            return true;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return true;
        }
        String keyPrefix = isCredentialOperation(method, path) ? "credential:user:" : "api:user:";
        int capacity = keyPrefix.startsWith("credential:") ? properties.credentialLimit() : properties.apiLimit();
        Duration window = keyPrefix.startsWith("credential:")
                ? properties.credentialWindow() : properties.apiWindow();
        return allow(response, keyPrefix + authentication.getName(), capacity, window);
    }

    int bucketCount() {
        return buckets.size();
    }

    private boolean allow(HttpServletResponse response, String key, int capacity, Duration window) throws IOException {
        BucketEntry entry = entry(key, capacity, window);
        if (entry == null) {
            writeLimited(response, FULL_MAP_RETRY_NANOS);
            return false;
        }
        entry.lastAccessMillis = System.currentTimeMillis();
        var probe = entry.bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return true;
        }
        writeLimited(response, probe.getNanosToWaitForRefill());
        return false;
    }

    private BucketEntry entry(String key, int capacity, Duration window) {
        BucketEntry current = buckets.get(key);
        if (current != null) {
            return current;
        }
        synchronized (buckets) {
            cleanupExpired();
            current = buckets.get(key);
            if (current != null) {
                return current;
            }
            if (buckets.size() >= properties.maxBuckets()) {
                return null;
            }
            Bucket bucket = Bucket.builder()
                    .addLimit(limit -> limit.capacity(capacity).refillGreedy(capacity, window))
                    .build();
            BucketEntry created = new BucketEntry(bucket, System.currentTimeMillis());
            buckets.put(key, created);
            return created;
        }
    }

    private void cleanupExpired() {
        long now = System.currentTimeMillis();
        long last = lastCleanupMillis.get();
        if (now - last < 30_000 || !lastCleanupMillis.compareAndSet(last, now)) {
            return;
        }
        long expiresBefore = now - entryTtlMillis;
        buckets.entrySet().removeIf(entry -> entry.getValue().lastAccessMillis < expiresBefore);
    }

    private boolean isCredentialOperation(String method, String path) {
        return ("PUT".equals(method) || "DELETE".equals(method)) && "/api/github/connection".equals(path)
                || "POST".equals(method) && "/api/repositories".equals(path)
                || "POST".equals(method) && path.matches("/api/repositories/[0-9]+/webhook-secret");
    }

    private void writeLimited(HttpServletResponse response, long waitNanos) throws IOException {
        long retryAfter = Math.max(1, (waitNanos + 999_999_999L) / 1_000_000_000L);
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(retryAfter));
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"rate_limit_exceeded\",\"message\":\"Too many requests\"}");
    }

    private static final class BucketEntry {
        private final Bucket bucket;
        private volatile long lastAccessMillis;

        private BucketEntry(Bucket bucket, long lastAccessMillis) {
            this.bucket = bucket;
            this.lastAccessMillis = lastAccessMillis;
        }
    }
}
