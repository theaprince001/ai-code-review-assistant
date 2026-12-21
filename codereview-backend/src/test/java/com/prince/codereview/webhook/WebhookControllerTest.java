package com.prince.codereview.webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prince.codereview.model.PullRequest;
import com.prince.codereview.model.Repository;
import com.prince.codereview.repository.PullRequestRepository;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookControllerTest {

    private static final String WEBHOOK_SECRET = "test-webhook-secret";
    private static final String PAYLOAD = """
            {"action":"opened","pull_request":{"number":12,"title":"Review me",
             "user":{"login":"developer"},"head":{"ref":"feature/review"}}}
            """;

    @Test
    void acceptsSignedPullRequestAndAcknowledgesDuplicateDelivery() throws Exception {
        Fixture fixture = fixture();
        String signature = signature(PAYLOAD);

        ResponseEntity<String> created = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-1", signature, PAYLOAD);
        ResponseEntity<String> duplicate = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-1", signature, PAYLOAD);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).isEqualTo("Job created");
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(duplicate.getBody()).isEqualTo("Duplicate ignored");
        assertThat(fixture.savedPullRequest().get().getGithubPrNumber()).isEqualTo(12);
        assertThat(fixture.savedPullRequest().get().getStatus()).isEqualTo("OPEN");
        assertThat(fixture.jobInsertCalls()).hasValue(2);
        assertThat(fixture.uniqueDeliveries()).containsExactly("delivery-1");
    }

    @Test
    void rejectsInvalidSignatureBeforeCreatingAJob() {
        Fixture fixture = fixture();

        ResponseEntity<String> response = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-2", "sha256=invalid", PAYLOAD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(fixture.jobInsertCalls()).hasValue(0);
        assertThat(fixture.savedPullRequest().get()).isNull();
    }

    private Fixture fixture() {
        Repository repository = new Repository();
        repository.setId(9L);
        repository.setWebhookSecret(WEBHOOK_SECRET);
        AtomicReference<PullRequest> savedPullRequest = new AtomicReference<>();
        AtomicInteger jobInsertCalls = new AtomicInteger();
        Set<String> uniqueDeliveries = new HashSet<>();

        RepositoryRepository repositories = (RepositoryRepository) Proxy.newProxyInstance(
                RepositoryRepository.class.getClassLoader(),
                new Class<?>[]{RepositoryRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "findById" -> Optional.of(repository);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        PullRequestRepository pullRequests = (PullRequestRepository) Proxy.newProxyInstance(
                PullRequestRepository.class.getClassLoader(),
                new Class<?>[]{PullRequestRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "findByRepositoryIdAndGithubPrNumber" -> Optional.ofNullable(savedPullRequest.get());
                    case "save" -> {
                        PullRequest pullRequest = (PullRequest) arguments[0];
                        pullRequest.setId(10L);
                        savedPullRequest.set(pullRequest);
                        yield pullRequest;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        ReviewJobRepository jobs = (ReviewJobRepository) Proxy.newProxyInstance(
                ReviewJobRepository.class.getClassLoader(),
                new Class<?>[]{ReviewJobRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "insertJobIfAbsent" -> {
                        jobInsertCalls.incrementAndGet();
                        yield uniqueDeliveries.add((String) arguments[1]) ? 1 : 0;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        WebhookService service = new WebhookService(repositories, pullRequests, jobs);
        WebhookController controller = new WebhookController(
                new WebhookSignatureVerifier(), repositories, service, new ObjectMapper());
        return new Fixture(controller, savedPullRequest, jobInsertCalls, uniqueDeliveries);
    }

    private String signature(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + java.util.HexFormat.of().formatHex(digest);
    }

    private record Fixture(
            WebhookController controller,
            AtomicReference<PullRequest> savedPullRequest,
            AtomicInteger jobInsertCalls,
            Set<String> uniqueDeliveries) {
    }
}
