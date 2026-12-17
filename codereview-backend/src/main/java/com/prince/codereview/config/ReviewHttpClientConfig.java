package com.prince.codereview.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class ReviewHttpClientConfig {

    @Bean
    @Qualifier("githubRestClient")
    RestClient githubRestClient(
            @Value("${github.api-base:https://api.github.com}") String apiBase,
            @Value("${github.timeout-seconds:30}") int timeoutSeconds) {
        return RestClient.builder()
                .baseUrl(apiBase)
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

    private SimpleClientHttpRequestFactory requestFactory(int timeoutSeconds) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("HTTP timeout must be positive");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return factory;
    }
}
