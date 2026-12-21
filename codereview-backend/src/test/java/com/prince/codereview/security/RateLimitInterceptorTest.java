package com.prince.codereview.security;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitInterceptorTest {

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatedUsersHaveIndependentBucketsAndLimitedRequestsIncludeRetryInformation() throws Exception {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(properties(10, 1, 1));

        assertThat(request(interceptor, "GET", "/api/repositories", "10.0.0.1", "user-1").getStatus())
                .isEqualTo(HttpServletResponse.SC_OK);
        MockHttpServletResponse limited = request(interceptor, "GET", "/api/repositories", "10.0.0.1", "user-1");
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
        assertThat(limited.getContentAsString()).contains("rate_limit_exceeded");
        assertThat(request(interceptor, "GET", "/api/repositories", "10.0.0.1", "user-2").getStatus())
                .isEqualTo(HttpServletResponse.SC_OK);
    }

    @Test
    void registrationLimitsUseSocketPeerAndIgnoreForwardedHeaders() throws Exception {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(properties(10, 1, 10));
        MockHttpServletRequest first = new MockHttpServletRequest("POST", "/api/auth/register");
        first.setRemoteAddr("10.0.0.2");
        first.addHeader("X-Forwarded-For", "198.51.100.1");
        assertThat(interceptor.preHandle(first, new MockHttpServletResponse(), new Object())).isTrue();

        MockHttpServletRequest second = new MockHttpServletRequest("POST", "/api/auth/register");
        second.setRemoteAddr("10.0.0.2");
        second.addHeader("X-Forwarded-For", "198.51.100.2");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(second, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(429);
    }

    @Test
    void legacyClaimSharesTheRegistrationLimitAndCredentialActionsShareTheirOwnUserBucket() throws Exception {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(properties(10, 1, 10));
        assertThat(request(interceptor, "POST", "/api/auth/register", "10.0.0.4", null).getStatus())
                .isEqualTo(HttpServletResponse.SC_OK);
        assertThat(request(interceptor, "POST", "/api/auth/legacy-claim", "10.0.0.4", null).getStatus())
                .isEqualTo(429);

        assertThat(request(interceptor, "PUT", "/api/github/connection", "10.0.0.5", "user-1").getStatus())
                .isEqualTo(HttpServletResponse.SC_OK);
        assertThat(request(interceptor, "POST", "/api/repositories/7/webhook-secret", "10.0.0.5", "user-1").getStatus())
                .isEqualTo(429);
        assertThat(request(interceptor, "POST", "/api/repositories/7/webhook-secret", "10.0.0.5", "user-2").getStatus())
                .isEqualTo(HttpServletResponse.SC_OK);
    }

    @Test
    void concurrentRequestsCannotConsumeMoreThanTheBucketCapacity() throws Exception {
        int capacity = 10;
        RateLimitInterceptor interceptor = new RateLimitInterceptor(properties(100, 100, capacity));
        int requests = 64;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        AtomicInteger allowed = new AtomicInteger();
        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int index = 0; index < requests; index++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    if (request(interceptor, "GET", "/api/repositories", "10.0.0.6", "same-user").getStatus()
                            == HttpServletResponse.SC_OK) {
                        allowed.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
            assertThat(allowed).hasValue(capacity);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void bucketStorageHasAHardConfiguredUpperBound() throws Exception {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(properties(2, 1, 10));
        assertThat(request(interceptor, "POST", "/api/auth/register", "10.0.0.1", null).getStatus()).isEqualTo(200);
        assertThat(request(interceptor, "POST", "/api/auth/register", "10.0.0.2", null).getStatus()).isEqualTo(200);
        MockHttpServletResponse full = request(interceptor, "POST", "/api/auth/register", "10.0.0.3", null);

        assertThat(full.getStatus()).isEqualTo(429);
        assertThat(interceptor.bucketCount()).isEqualTo(2);
    }

    private MockHttpServletResponse request(RateLimitInterceptor interceptor, String method,
                                            String path, String address, String user) throws Exception {
        if (user == null) {
            SecurityContextHolder.clearContext();
        } else {
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(user, "", List.of()));
        }
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(address);
        MockHttpServletResponse response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, new Object());
        return response;
    }

    private RateLimitProperties properties(int maxBuckets, int registrationLimit, int apiLimit) {
        return new RateLimitProperties(maxBuckets, registrationLimit, Duration.ofHours(1),
                registrationLimit, Duration.ofHours(1), apiLimit, Duration.ofHours(1),
                1, Duration.ofHours(1));
    }
}
