package com.prince.codereview.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;

@Configuration
public class ReviewHttpClientConfig {

    @Bean
    @Qualifier("githubRestClient")
    RestClient githubRestClient(
            @Value("${github.api-base:https://api.github.com}") String apiBase,
            @Value("${github.timeout-seconds:30}") int timeoutSeconds) {
        return RestClient.builder()
                .baseUrl(validateApiBase(apiBase))
                .requestFactory(requestFactory(timeoutSeconds))
                .build();
    }

    @Bean
    @Qualifier("groqRestClient")
    RestClient groqRestClient(
            @Value("${groq.timeout-seconds:60}") int timeoutSeconds) {
        return RestClient.builder()
                .baseUrl("https://api.groq.com/openai/v1")
                .requestFactory(requestFactory(timeoutSeconds))
                .build();
    }

    NoRedirectRequestFactory requestFactory(int timeoutSeconds) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("HTTP timeout must be positive");
        }
        NoRedirectRequestFactory factory = new NoRedirectRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return factory;
    }

    private String validateApiBase(String apiBase) {
        URI uri;
        try {
            uri = URI.create(apiBase == null ? "" : apiBase.trim());
        } catch (IllegalArgumentException exception) {
            throw invalidApiBase();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        boolean loopbackHttp = "http".equals(scheme)
                && host != null
                && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host));
        if (host == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || (!"https".equals(scheme) && !loopbackHttp)) {
            throw invalidApiBase();
        }
        return uri.toString().replaceAll("/+$", "");
    }

    private IllegalStateException invalidApiBase() {
        return new IllegalStateException(
                "GITHUB_API_BASE must use HTTPS and must not include credentials, a query, or a fragment");
    }

    static class NoRedirectRequestFactory extends SimpleClientHttpRequestFactory {
        @Override
        protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
            super.prepareConnection(connection, httpMethod);
            connection.setInstanceFollowRedirects(false);
        }
    }
}
