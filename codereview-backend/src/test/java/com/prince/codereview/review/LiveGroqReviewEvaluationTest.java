package com.prince.codereview.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in synthetic evaluation. It never runs as part of normal Maven verification. */
class LiveGroqReviewEvaluationTest {

    private static final int MAX_LIVE_REQUESTS = 12;
    private static final int MAX_PAIRS = 6;
    private static final long REQUEST_INTERVAL_MILLIS = 6_500;
    private static final int MAX_FINAL_REQUESTS = 6;
    private static final long FINAL_REQUEST_INTERVAL_MILLIS = 65_000;
    private static final Path OUTPUT_DIRECTORY = Path.of("target", "sprint7-evaluation");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void runsOnlyWhenExplicitlyEnabledAndStaysWithinTheRequestBudget() throws Exception {
        assumeTrue(Boolean.getBoolean("patchvane.live-evaluation"), "Live Groq evaluation is opt-in");
        String stage = System.getProperty("patchvane.evaluation-stage", "");
        assertThat(stage).isIn("baseline", "updated", "final");
        String apiKey = System.getenv("GROQ_API_KEY");
        String model = System.getenv("GROQ_MODEL");
        assertThat(apiKey).isNotBlank();
        assertThat(model).isEqualTo("openai/gpt-oss-120b");

        if (stage.equals("final")) {
            runFinalEvaluation(apiKey, model);
            return;
        }

        Files.createDirectories(OUTPUT_DIRECTORY);
        Path ledgerPath = OUTPUT_DIRECTORY.resolve("request-ledger.json");
        Ledger ledger = readLedger(ledgerPath);
        assertThat(ledger.requestCount()).isBetween(0, MAX_LIVE_REQUESTS);
        List<Fixture> fixtures = readFixtures().stream().filter(Fixture::liveEvaluation).toList();
        assertThat(fixtures).hasSize(MAX_PAIRS);

        if (stage.equals("baseline")) {
            assertThat(ledger.baselineCompleted()).isFalse();
            assertThat(ledger.requestCount()).isZero();
        } else {
            assertThat(ledger.baselineCompleted()).isTrue();
            assertThat(ledger.updatedCompleted()).isFalse();
        }

        ResponseCapture capture = new ResponseCapture(objectMapper);
        GroqAIReviewService service = createService(apiKey, model, capture);

        int plannedCount = stage.equals("baseline") ? initialPairLimit(fixtures.size()) : ledger.baselineFixtureCount();
        if (stage.equals("updated")) {
            // This capture has not seen an updated response yet; use the remaining value saved by baseline.
            int available = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, ledger.remainingRequests()));
            plannedCount = Math.min(plannedCount, available);
        }
        List<FixtureResult> results = new ArrayList<>();
        for (int index = 0; index < plannedCount; index++) {
            if (ledger.requestCount() >= MAX_LIVE_REQUESTS) {
                break;
            }
            if (!results.isEmpty()) {
                Thread.sleep(REQUEST_INTERVAL_MILLIS);
            }
            Fixture fixture = fixtures.get(index);
            ledger = ledger.withRequestCount(ledger.requestCount() + 1);
            writeLedger(ledgerPath, ledger);
            capture.clear();
            long started = System.nanoTime();
            try {
                List<ReviewFinding> findings = service.review(toChangedFile(fixture));
                long latencyMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                results.add(FixtureResult.success(fixture.id(), latencyMillis, findings, capture.snapshot()));
                if (stage.equals("baseline") && index == 0 && capture.remainingRequests() >= 0) {
                    int quotaLimitedPairs = (int) Math.min(MAX_PAIRS, (capture.remainingRequests() + 1) / 2);
                    plannedCount = Math.min(plannedCount, Math.max(1, quotaLimitedPairs));
                }
                if (capture.remainingRequests() == 0) {
                    break;
                }
            } catch (ReviewIntegrationException exception) {
                long latencyMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                results.add(FixtureResult.failure(fixture.id(), latencyMillis, safeError(exception), capture.snapshot()));
                if (exception.getMessage() != null && exception.getMessage().contains("HTTP 429")) {
                    break;
                }
            }
        }

        long remainingRequests = capture.remainingRequests();
        if (remainingRequests < 0) {
            remainingRequests = ledger.remainingRequests();
        }
        if (stage.equals("baseline")) {
            ledger = ledger.withBaseline(results.size(), remainingRequests);
        } else {
            ledger = ledger.withUpdatedCompleted(true, remainingRequests);
        }
        writeLedger(ledgerPath, ledger);
        objectMapper.writerWithDefaultPrettyPrinter()
                .writeValue(OUTPUT_DIRECTORY.resolve(stage + "-live.json").toFile(), results);

        long totalPromptTokens = results.stream().mapToLong(result -> result.usage().promptTokens()).sum();
        long totalCompletionTokens = results.stream().mapToLong(result -> result.usage().completionTokens()).sum();
        long totalLatencyMillis = results.stream().mapToLong(FixtureResult::latencyMillis).sum();
        System.out.printf("SPRINT7_LIVE stage=%s requests=%d findings=%d promptTokens=%d completionTokens=%d latencyMs=%d remainingRequests=%d%n",
                stage, results.size(), results.stream().mapToInt(result -> result.findings().size()).sum(),
                totalPromptTokens, totalCompletionTokens, totalLatencyMillis, remainingRequests);
        assertThat(ledger.requestCount()).isLessThanOrEqualTo(MAX_LIVE_REQUESTS);
    }

    @Test
    void marksMissingProviderUsageAsUnavailable() {
        assertThat(Usage.unavailable().promptTokens()).isEqualTo(-1);
        assertThat(Usage.unavailable().completionTokens()).isEqualTo(-1);
    }

    @Test
    void recordsFinalRequestAttemptsInTheCumulativeLedgerBeforeSending() {
        Ledger historicalStages = new Ledger(12, 6, 89, true, true, 0, false);

        Ledger attempted = historicalStages.withFinalAttemptStarted(-1);

        assertThat(attempted.requestCount()).isEqualTo(13);
        assertThat(attempted.finalRequestCount()).isEqualTo(1);
        assertThat(attempted.remainingRequests()).isEqualTo(-1);
        assertThat(attempted.finalCompleted()).isFalse();
    }

    @Test
    void readsHistoricalLedgersWithoutFinalStageFields() throws IOException {
        Path legacyLedger = Files.createTempFile("review-evaluation-ledger-", ".json");
        try {
            Files.writeString(legacyLedger, """
                    {"requestCount":12,"baselineFixtureCount":6,"remainingRequests":89,
                     "baselineCompleted":true,"updatedCompleted":true}
                    """);

            Ledger ledger = readLedger(legacyLedger);

            assertThat(ledger.requestCount()).isEqualTo(12);
            assertThat(ledger.finalRequestCount()).isZero();
            assertThat(ledger.finalCompleted()).isFalse();
        } finally {
            Files.deleteIfExists(legacyLedger);
        }
    }

    private void runFinalEvaluation(String apiKey, String model) throws Exception {
        Files.createDirectories(OUTPUT_DIRECTORY);
        Path resultPath = OUTPUT_DIRECTORY.resolve("final-live.json");
        Path ledgerPath = OUTPUT_DIRECTORY.resolve("request-ledger.json");
        FinalEvaluation evaluation = readFinalEvaluation(resultPath);
        Ledger ledger = readLedger(ledgerPath);
        List<Fixture> fixtures = readFixtures().stream().filter(Fixture::liveEvaluation).toList();
        assertThat(fixtures).hasSize(MAX_FINAL_REQUESTS);
        assertThat(evaluation.callsReserved()).isBetween(0, MAX_FINAL_REQUESTS);
        assertThat(ledger.baselineCompleted()).isTrue();
        assertThat(ledger.updatedCompleted()).isTrue();
        assertThat(ledger.finalRequestCount()).isBetween(0, MAX_FINAL_REQUESTS);
        assertThat(ledger.finalRequestCount()).isEqualTo(evaluation.callsReserved())
                .as("the cumulative request ledger must retain every final attempt");
        assertThat(ledger.finalCompleted()).isEqualTo(evaluation.complete());
        assertThat(evaluation.callsReserved()).isEqualTo(evaluation.results().size())
                .as("a reserved request without saved evidence is never retried");
        assertThat(evaluation.results().size()).isLessThanOrEqualTo(fixtures.size());
        assertThat(evaluation.stopReason())
                .as("a quota or provider stop is not resumed automatically")
                .isNull();

        ResponseCapture capture = new ResponseCapture(objectMapper);
        GroqAIReviewService service = createService(apiKey, model, capture);
        ReviewEngineService reviewEngine = new ReviewEngineService();
        for (int index = evaluation.results().size(); index < fixtures.size(); index++) {
            if (evaluation.callsReserved() >= MAX_FINAL_REQUESTS) {
                evaluation = evaluation.withStopReason("six-request authorization limit reached");
                writeFinalEvaluation(resultPath, evaluation);
                break;
            }

            waitForFinalPacing(evaluation.lastResponseAtEpochMillis());
            Fixture fixture = fixtures.get(index);
            ledger = ledger.withFinalAttemptStarted(evaluation.remainingRequests());
            writeLedger(ledgerPath, ledger);
            evaluation = evaluation.reserveCall();
            writeFinalEvaluation(resultPath, evaluation);
            capture.clear();
            long started = System.nanoTime();
            FinalFixtureResult result;
            boolean successfulResponse = false;
            try {
                List<ChangedFile> changedFiles = toChangedFile(fixture);
                List<ReviewFinding> findings = service.review(changedFiles);
                ReviewEngineResult review = reviewEngine.evaluate(
                        new ReviewPipelineResult(changedFiles, List.of(), findings));
                long latencyMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                result = FinalFixtureResult.success(fixture.id(), fixture.split(), fixture.path(), latencyMillis,
                        findings, ReviewSnapshot.from(review), capture.snapshot());
                successfulResponse = true;
            } catch (ReviewIntegrationException exception) {
                long latencyMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                result = FinalFixtureResult.failure(fixture.id(), fixture.split(), fixture.path(), latencyMillis,
                        safeError(exception), capture.snapshot());
            } catch (IllegalArgumentException exception) {
                long latencyMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                result = FinalFixtureResult.failure(fixture.id(), fixture.split(), fixture.path(), latencyMillis,
                        "review response rejected by the review engine", capture.snapshot());
            }

            evaluation = evaluation.record(result, successfulResponse);
            writeFinalEvaluation(resultPath, evaluation);
            int remainingFixtures = fixtures.size() - evaluation.results().size();
            if (!successfulResponse) {
                evaluation = evaluation.withStopReason("provider or review response failed; no retry was sent");
            } else if (remainingFixtures > 0 && capture.remainingRequests() < 0) {
                evaluation = evaluation.withStopReason("provider did not return a request-quota header");
            } else if (remainingFixtures > 0 && capture.remainingRequests() < remainingFixtures) {
                evaluation = evaluation.withStopReason("reported request quota cannot cover the remaining fixtures");
            } else if (remainingFixtures == 0) {
                evaluation = evaluation.withComplete(true);
            }
            ledger = ledger.withFinalQuota(evaluation.remainingRequests(), evaluation.complete());
            writeLedger(ledgerPath, ledger);
            writeFinalEvaluation(resultPath, evaluation);
            if (evaluation.stopReason() != null || evaluation.complete()) {
                break;
            }
        }

        long promptTokens = totalTokenUsage(evaluation.results(), true);
        long completionTokens = totalTokenUsage(evaluation.results(), false);
        long totalLatencyMillis = evaluation.results().stream().mapToLong(FinalFixtureResult::latencyMillis).sum();
        System.out.printf("SPRINT7_FINAL requests=%d successes=%d findings=%d promptTokens=%s completionTokens=%s latencyMs=%d remainingRequests=%d remainingTokens=%d complete=%s stopReason=%s%n",
                evaluation.callsReserved(), evaluation.successfulResponses(),
                evaluation.results().stream().mapToInt(result -> result.findings().size()).sum(),
                formatTokenUsage(promptTokens), formatTokenUsage(completionTokens), totalLatencyMillis,
                evaluation.remainingRequests(),
                evaluation.remainingTokens(), evaluation.complete(),
                evaluation.stopReason() == null ? "none" : evaluation.stopReason());
        assertThat(evaluation.complete()).as("all six frozen fixtures must complete within the authorized budget").isTrue();
    }

    private long totalTokenUsage(List<FinalFixtureResult> results, boolean promptTokens) {
        if (results.isEmpty()) {
            return -1;
        }
        long total = 0;
        for (FinalFixtureResult result : results) {
            long count = promptTokens ? result.usage().promptTokens() : result.usage().completionTokens();
            if (count < 0) {
                return -1;
            }
            total += count;
        }
        return total;
    }

    private String formatTokenUsage(long tokenCount) {
        return tokenCount < 0 ? "unavailable" : Long.toString(tokenCount);
    }

    private GroqAIReviewService createService(String apiKey, String model, ResponseCapture capture) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(15));
        requestFactory.setReadTimeout(Duration.ofSeconds(90));
        RestClient client = RestClient.builder()
                .baseUrl("https://api.groq.com/openai/v1")
                .requestFactory(new BufferingClientHttpRequestFactory(requestFactory))
                .requestInterceptor((request, body, execution) -> {
                    ClientHttpResponse response = execution.execute(request, body);
                    capture.record(response);
                    return response;
                })
                .build();
        return new GroqAIReviewService(client, objectMapper, apiKey, model);
    }

    private void waitForFinalPacing(long lastResponseAtEpochMillis) throws InterruptedException {
        if (lastResponseAtEpochMillis <= 0) {
            return;
        }
        long elapsed = System.currentTimeMillis() - lastResponseAtEpochMillis;
        long remaining = FINAL_REQUEST_INTERVAL_MILLIS - elapsed;
        if (remaining > 0) {
            Thread.sleep(remaining);
        }
    }

    private FinalEvaluation readFinalEvaluation(Path path) throws IOException {
        if (!Files.exists(path)) {
            return FinalEvaluation.empty();
        }
        return objectMapper.readValue(path.toFile(), FinalEvaluation.class);
    }

    private void writeFinalEvaluation(Path path, FinalEvaluation evaluation) throws IOException {
        Path temporaryPath = path.resolveSibling(path.getFileName() + ".tmp");
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(temporaryPath.toFile(), evaluation);
        try {
            Files.move(temporaryPath, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporaryPath, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private int initialPairLimit(int fixtureCount) {
        return Math.min(fixtureCount, MAX_PAIRS);
    }

    private List<Fixture> readFixtures() throws IOException {
        try (var stream = getClass().getResourceAsStream("/review-evaluation/manifest.json")) {
            assertThat(stream).isNotNull();
            return objectMapper.readValue(stream, objectMapper.getTypeFactory().constructCollectionType(List.class, Fixture.class));
        }
    }

    private List<ChangedFile> toChangedFile(Fixture fixture) throws IOException {
        String source;
        try (var stream = getClass().getResourceAsStream("/review-evaluation/fixtures/" + fixture.path())) {
            assertThat(stream).isNotNull();
            source = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        String patch = "@@ -0,0 +1," + source.lines().count() + " @@\n"
                + source.lines().map(line -> "+" + line).reduce((first, second) -> first + "\n" + second).orElse("");
        return List.of(new ChangedFile(fixture.path(), "added", (int) source.lines().count(), 0, patch, source));
    }

    private Ledger readLedger(Path path) throws IOException {
        if (!Files.exists(path)) {
            return new Ledger(0, 0, -1, false, false, 0, false);
        }
        return objectMapper.readValue(path.toFile(), Ledger.class);
    }

    private void writeLedger(Path path, Ledger ledger) throws IOException {
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), ledger);
    }

    private String safeError(ReviewIntegrationException exception) {
        String message = exception.getMessage();
        if (message == null) {
            return "provider request failed";
        }
        if (message.contains("HTTP ")) {
            return message;
        }
        return message.contains("timeout") ? "provider timeout" : "provider response rejected";
    }

    private record Fixture(String id, String split, String path, boolean liveEvaluation,
                           List<JsonNode> expectedDefects, String cleanRationale) {
    }

    private record Ledger(int requestCount, int baselineFixtureCount, long remainingRequests,
                          boolean baselineCompleted, boolean updatedCompleted,
                          int finalRequestCount, boolean finalCompleted) {
        private Ledger withRequestCount(int count) {
            return new Ledger(count, baselineFixtureCount, remainingRequests, baselineCompleted, updatedCompleted,
                    finalRequestCount, finalCompleted);
        }

        private Ledger withBaseline(int count, long remaining) {
            return new Ledger(requestCount, count, remaining, true, updatedCompleted,
                    finalRequestCount, finalCompleted);
        }

        private Ledger withUpdatedCompleted(boolean completed, long remaining) {
            return new Ledger(requestCount, baselineFixtureCount, remaining, baselineCompleted, completed,
                    finalRequestCount, finalCompleted);
        }

        private Ledger withFinalAttemptStarted(long remaining) {
            return new Ledger(requestCount + 1, baselineFixtureCount, remaining, baselineCompleted, updatedCompleted,
                    finalRequestCount + 1, finalCompleted);
        }

        private Ledger withFinalQuota(long remaining, boolean completed) {
            return new Ledger(requestCount, baselineFixtureCount, remaining, baselineCompleted, updatedCompleted,
                    finalRequestCount, completed);
        }
    }

    private record FixtureResult(String fixtureId, long latencyMillis, List<ReviewFinding> findings,
                                 Usage usage, String error) {
        private static FixtureResult success(String id, long latency, List<ReviewFinding> findings, Usage usage) {
            return new FixtureResult(id, latency, findings, usage, null);
        }

        private static FixtureResult failure(String id, long latency, String error, Usage usage) {
            return new FixtureResult(id, latency, List.of(), usage, error);
        }
    }

    private record FinalEvaluation(int callsReserved, int successfulResponses, long remainingRequests,
                                   long remainingTokens, long lastResponseAtEpochMillis, boolean complete,
                                   String stopReason, List<FinalFixtureResult> results) {
        private FinalEvaluation {
            results = List.copyOf(results);
        }

        private static FinalEvaluation empty() {
            return new FinalEvaluation(0, 0, -1, -1, 0, false, null, List.of());
        }

        private FinalEvaluation reserveCall() {
            return new FinalEvaluation(callsReserved + 1, successfulResponses, remainingRequests,
                    remainingTokens, lastResponseAtEpochMillis, complete, stopReason, results);
        }

        private FinalEvaluation record(FinalFixtureResult result, boolean successful) {
            return new FinalEvaluation(callsReserved, successfulResponses + (successful ? 1 : 0),
                    result.usage().remainingRequests(), result.usage().remainingTokens(),
                    System.currentTimeMillis(), complete, stopReason, append(results, result));
        }

        private FinalEvaluation withStopReason(String reason) {
            return new FinalEvaluation(callsReserved, successfulResponses, remainingRequests,
                    remainingTokens, lastResponseAtEpochMillis, false, reason, results);
        }

        private FinalEvaluation withComplete(boolean value) {
            return new FinalEvaluation(callsReserved, successfulResponses, remainingRequests,
                    remainingTokens, lastResponseAtEpochMillis, value, null, results);
        }

        private static <T> List<T> append(List<T> values, T value) {
            List<T> result = new ArrayList<>(values);
            result.add(value);
            return List.copyOf(result);
        }
    }

    private record FinalFixtureResult(String fixtureId, String split, String path, long latencyMillis,
                                      List<ReviewFinding> findings, ReviewSnapshot review,
                                      Usage usage, String error) {
        private FinalFixtureResult {
            findings = List.copyOf(findings);
        }

        private static FinalFixtureResult success(String id, String split, String path, long latency,
                                                  List<ReviewFinding> findings, ReviewSnapshot review, Usage usage) {
            return new FinalFixtureResult(id, split, path, latency, findings, review, usage, null);
        }

        private static FinalFixtureResult failure(String id, String split, String path, long latency,
                                                  String error, Usage usage) {
            return new FinalFixtureResult(id, split, path, latency, List.of(), null, usage, error);
        }
    }

    private record ReviewSnapshot(int overallScore, int qualityScore, int securityScore,
                                  int maintainabilityScore, String summary, String risks) {
        private static ReviewSnapshot from(ReviewEngineResult review) {
            return new ReviewSnapshot(review.overallScore(), review.qualityScore(), review.securityScore(),
                    review.maintainabilityScore(), review.summaryText(), review.risksText());
        }
    }

    private record Usage(long promptTokens, long completionTokens, long requestLimit, long remainingRequests,
                         long tokenLimit, long remainingTokens) {
        private static Usage unavailable() {
            return new Usage(-1, -1, -1, -1, -1, -1);
        }
    }

    private static final class ResponseCapture {
        private final ObjectMapper objectMapper;
        private Usage last = Usage.unavailable();

        private ResponseCapture(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        private void clear() {
            last = Usage.unavailable();
        }

        private void record(ClientHttpResponse response) throws IOException {
            long requestLimit = parseHeader(response, "x-ratelimit-limit-requests");
            long remainingRequests = parseHeader(response, "x-ratelimit-remaining-requests");
            long tokenLimit = parseHeader(response, "x-ratelimit-limit-tokens");
            long remainingTokens = parseHeader(response, "x-ratelimit-remaining-tokens");
            JsonNode body = objectMapper.readTree(response.getBody());
            JsonNode usage = body == null ? null : body.get("usage");
            long promptTokens = tokenCount(usage, "prompt_tokens");
            long completionTokens = tokenCount(usage, "completion_tokens");
            last = new Usage(promptTokens, completionTokens, requestLimit, remainingRequests,
                    tokenLimit, remainingTokens);
        }

        private long remainingRequests() {
            return last.remainingRequests();
        }

        private Usage snapshot() {
            return last;
        }

        private long parseHeader(ClientHttpResponse response, String name) {
            try {
                String value = response.getHeaders().getFirst(name);
                return value == null ? -1 : Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }

        private long tokenCount(JsonNode usage, String field) {
            JsonNode value = usage == null ? null : usage.get(field);
            return value != null && value.isIntegralNumber() && value.canConvertToLong()
                    ? value.asLong() : -1;
        }
    }
}
