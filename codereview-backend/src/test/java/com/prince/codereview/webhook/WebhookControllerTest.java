package com.prince.codereview.webhook;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prince.codereview.model.PullRequest;
import com.prince.codereview.model.Repository;
import com.prince.codereview.repository.PullRequestRepository;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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
            {"action":"opened","repository":{"id":99},"pull_request":{"number":12,"title":"Review me",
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

    @Test
    void oldWebhookSecretIsRejectedAfterRotation() throws Exception {
        Fixture fixture = fixture();
        String oldSignature = signature(PAYLOAD);
        fixture.repository().setWebhookSecret("rotated-webhook-secret");

        ResponseEntity<String> oldSecretResponse = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-old-secret", oldSignature, PAYLOAD);
        ResponseEntity<String> newSecretResponse = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-new-secret", signature(PAYLOAD, "rotated-webhook-secret"), PAYLOAD);

        assertThat(oldSecretResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(newSecretResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fixture.jobInsertCalls()).hasValue(1);
    }

    @Test
    void rejectsAValidlySignedPayloadForAnotherRepository() throws Exception {
        Fixture fixture = fixture();
        String payload = PAYLOAD.replace("\"id\":99", "\"id\":100");

        ResponseEntity<String> response = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-mismatch", signature(payload), payload);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(fixture.jobInsertCalls()).hasValue(0);
    }

    @Test
    void inactiveRepositoryCannotAcceptWebhookWork() throws Exception {
        Fixture fixture = fixture();
        fixture.repository().setActive(false);

        ResponseEntity<String> response = fixture.controller().handleWebhook(
                9L, "pull_request", "delivery-inactive", signature(PAYLOAD), PAYLOAD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(fixture.jobInsertCalls()).hasValue(0);
    }

    @Test
    void doesNotLogClientSuppliedDeliveryIdentifiers() throws Exception {
        Fixture fixture = fixture();
        String deliveryIdentifier = "synthetic-secret-header-value";
        Logger controllerLogger = (Logger) LoggerFactory.getLogger(WebhookController.class);
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(WebhookService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        controllerLogger.addAppender(appender);
        serviceLogger.addAppender(appender);
        try {
            fixture.controller().handleWebhook(9L, "pull_request", deliveryIdentifier,
                    signature(PAYLOAD), PAYLOAD);
            String malformedPayload = PAYLOAD.replace("\"title\":\"Review me\"", "\"title\":\" \"");
            fixture.controller().handleWebhook(9L, "pull_request", deliveryIdentifier,
                    signature(malformedPayload), malformedPayload);

            assertThat(appender.list).isNotEmpty().allSatisfy(event ->
                    assertThat(event.getFormattedMessage()).doesNotContain(deliveryIdentifier));
        } finally {
            controllerLogger.detachAppender(appender);
            serviceLogger.detachAppender(appender);
            appender.stop();
        }
    }

    private Fixture fixture() {
        Repository repository = new Repository();
        repository.setId(9L);
        repository.setGithubRepoId(99L);
        repository.setWebhookSecret(WEBHOOK_SECRET);
        AtomicReference<PullRequest> savedPullRequest = new AtomicReference<>();
        AtomicInteger jobInsertCalls = new AtomicInteger();
        Set<String> uniqueDeliveries = new HashSet<>();

        RepositoryRepository repositories = (RepositoryRepository) Proxy.newProxyInstance(
                RepositoryRepository.class.getClassLoader(),
                new Class<?>[]{RepositoryRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "findById", "findByIdForUpdate" -> Optional.of(repository);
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
        return new Fixture(controller, repository, savedPullRequest, jobInsertCalls, uniqueDeliveries);
    }

    private String signature(String payload) throws Exception {
        return signature(payload, WEBHOOK_SECRET);
    }

    private String signature(String payload, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + java.util.HexFormat.of().formatHex(digest);
    }

    private record Fixture(
            WebhookController controller,
            Repository repository,
            AtomicReference<PullRequest> savedPullRequest,
            AtomicInteger jobInsertCalls,
            Set<String> uniqueDeliveries) {
    }
}
