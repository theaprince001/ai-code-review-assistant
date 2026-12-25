package com.prince.codereview.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prince.codereview.model.JobStatus;
import com.prince.codereview.model.PullRequest;
import com.prince.codereview.model.Repository;
import com.prince.codereview.model.ReviewComment;
import com.prince.codereview.model.ReviewJob;
import com.prince.codereview.model.ReviewResult;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.ReviewCommentRepository;
import com.prince.codereview.repository.ReviewJobRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import com.prince.codereview.review.GitHubDiffService;
import com.prince.codereview.review.GitHubPatEncryptionService;
import com.prince.codereview.review.GroqAIReviewService;
import com.prince.codereview.review.ReviewEngineService;
import com.prince.codereview.review.ReviewPipelineService;
import com.prince.codereview.review.ReviewResultPersistenceService;
import com.prince.codereview.review.SemgrepCommandRunner;
import com.prince.codereview.review.SemgrepStaticAnalysisService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ReviewJobPipelineIntegrationTest {

    @Test
    void processesAQueuedJobThroughGitHubSemgrepAndGroqOutsideTheClaimTransaction() {
        Fixture fixture = createFixture(false);

        fixture.worker().processNextJob();

        assertThat(fixture.job().getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(fixture.job().getAttempts()).isEqualTo(1);
        assertThat(fixture.job().getCompletedAt()).isNotNull();
        assertThat(fixture.job().getLastError()).isNull();
        assertThat(fixture.persistedResults()).singleElement().satisfies(result -> {
            assertThat(result.getQualityScore()).isEqualTo(77);
            assertThat(result.getSecurityScore()).isEqualTo(100);
            assertThat(result.getSummaryText()).contains("2 unique finding(s)");
            assertThat(result.getReviewedHeadSha()).isEqualTo("head-sha");
            assertThat(result.getPublicationStatus()).isEqualTo(com.prince.codereview.model.PublicationStatus.PENDING);
        });
        assertThat(fixture.persistedComments()).hasSize(2);
        assertThat(fixture.persistedComments()).allSatisfy(comment ->
                assertThat(comment.getInlineEligible()).isTrue());
        fixture.githubServer().verify();
        fixture.groqServer().verify();
    }

    @Test
    void requeuesTheJobWhenGroqReturnsAnExternalServiceFailure() {
        Fixture fixture = createFixture(true);

        fixture.worker().processNextJob();

        assertThat(fixture.job().getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(fixture.job().getAttempts()).isEqualTo(1);
        assertThat(fixture.job().getLockedAt()).isNull();
        assertThat(fixture.job().getLastError()).isEqualTo("Groq API request failed with HTTP 503");
        assertThat(fixture.persistedResults()).isEmpty();
        assertThat(fixture.persistedComments()).isEmpty();
        fixture.githubServer().verify();
        fixture.groqServer().verify();
    }

    private Fixture createFixture(boolean groqUnavailable) {
        RestClient.Builder githubBuilder = RestClient.builder().baseUrl("https://github.test");
        MockRestServiceServer githubServer = MockRestServiceServer.bindTo(githubBuilder).build();
        RestClient githubClient = githubBuilder.build();
        expectGitHubDiff(githubServer);

        RestClient.Builder groqBuilder = RestClient.builder().baseUrl("https://groq.test/openai/v1");
        MockRestServiceServer groqServer = MockRestServiceServer.bindTo(groqBuilder).build();
        RestClient groqClient = groqBuilder.build();
        if (groqUnavailable) {
            groqServer.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                    .andRespond(withServiceUnavailable());
        } else {
            groqServer.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                    .andExpect(jsonPath("$.response_format.type").value("json_schema"))
                    .andExpect(jsonPath("$.response_format.json_schema.strict").value(true))
                    .andExpect(jsonPath("$.max_completion_tokens").value(1024))
                    .andRespond(withSuccess(validGroqCompletion(), MediaType.APPLICATION_JSON));
        }

        SemgrepCommandRunner semgrep = (arguments, workingDirectory, timeout) ->
                new SemgrepCommandRunner.ProcessOutput(0, """
                        {"results":[{"check_id":"java.rule","path":"src/Main.java",
                          "start":{"line":1},"extra":{"severity":"WARNING","message":"Check this code."}}],
                         "errors":[]}
                        """);
        SemgrepStaticAnalysisService staticAnalysis = new SemgrepStaticAnalysisService(
                semgrep, new ObjectMapper(), 10);
        ReviewPipelineService pipeline = new ReviewPipelineService(
                new GitHubDiffService(githubClient),
                staticAnalysis,
                new GroqAIReviewService(groqClient, new ObjectMapper(), "test-groq-key", "test-model"));

        GitHubPatEncryptionService patEncryptionService = new GitHubPatEncryptionService(
                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        ReviewJob job = createJob(patEncryptionService);
        ReviewJobRepository jobRepository = createJobRepository(job);
        List<ReviewResult> persistedResults = new java.util.ArrayList<>();
        List<ReviewComment> persistedComments = new java.util.ArrayList<>();
        ReviewResultRepository resultRepository = createResultRepository(persistedResults);
        ReviewCommentRepository commentRepository = createCommentRepository(persistedComments);
        TransactionTemplate transactions = new TransactionTemplate(new NoopTransactionManager());
        ReviewJobWorker worker = new ReviewJobWorker(
                jobRepository,
                transactions,
                pipeline,
                new ReviewEngineService(),
                new ReviewResultPersistenceService(jobRepository, resultRepository, commentRepository),
                patEncryptionService);
        return new Fixture(job, worker, githubServer, groqServer, persistedResults, persistedComments);
    }

    private void expectGitHubDiff(MockRestServiceServer server) {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andExpect(header("Authorization", "Bearer test-github-token"))
                .andRespond(withSuccess("{\"head\":{\"sha\":\"head-sha\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andExpect(header("Authorization", "Bearer test-github-token"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Main.java","status":"modified","additions":1,"deletions":1,
                          "patch":"@@ -1 +1 @@\\n-old\\n+new"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/contents/src/Main.java?ref=head-sha"))
                .andExpect(header("Authorization", "Bearer test-github-token"))
                .andRespond(withSuccess("class Main {}\n", MediaType.TEXT_PLAIN));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andExpect(header("Authorization", "Bearer test-github-token"))
                .andRespond(withSuccess("{\"head\":{\"sha\":\"head-sha\"}}", MediaType.APPLICATION_JSON));
    }

    private String validGroqCompletion() {
        ObjectMapper mapper = new ObjectMapper();
        String findings = mapper.valueToTree(Map.of("findings", List.of(Map.of(
                "filePath", "src/Main.java",
                "lineNumber", 1,
                "severity", "HIGH",
                "category", "CODE_QUALITY",
                "title", "Review",
                "description", "Potential defect")))).toString();
        return mapper.valueToTree(Map.of("choices", List.of(Map.of(
                "message", Map.of("content", findings))))).toString();
    }

    private ReviewJobRepository createJobRepository(ReviewJob job) {
        return (ReviewJobRepository) Proxy.newProxyInstance(
                ReviewJobRepository.class.getClassLoader(),
                new Class<?>[]{ReviewJobRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "findNextPendingJob" -> Optional.of(job);
                    case "findById" -> Optional.of(job);
                    case "save" -> arguments[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private ReviewResultRepository createResultRepository(List<ReviewResult> savedResults) {
        return (ReviewResultRepository) Proxy.newProxyInstance(
                ReviewResultRepository.class.getClassLoader(),
                new Class<?>[]{ReviewResultRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "existsByReviewJobId" -> false;
                    case "save" -> {
                        ReviewResult result = (ReviewResult) arguments[0];
                        result.setId(1L);
                        savedResults.add(result);
                        yield result;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private ReviewCommentRepository createCommentRepository(List<ReviewComment> savedComments) {
        return (ReviewCommentRepository) Proxy.newProxyInstance(
                ReviewCommentRepository.class.getClassLoader(),
                new Class<?>[]{ReviewCommentRepository.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "saveAll" -> {
                        Iterable<?> comments = (Iterable<?>) arguments[0];
                        comments.forEach(comment -> savedComments.add((ReviewComment) comment));
                        yield comments;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private ReviewJob createJob(GitHubPatEncryptionService patEncryptionService) {
        User user = new User();
        user.setId(1L);
        user.setEncryptedPat(patEncryptionService.encrypt("test-github-token"));
        Repository repository = new Repository();
        repository.setId(2L);
        repository.setUser(user);
        repository.setFullName("acme/widget");
        PullRequest pullRequest = new PullRequest();
        pullRequest.setId(3L);
        pullRequest.setRepository(repository);
        pullRequest.setGithubPrNumber(42);
        ReviewJob job = new ReviewJob();
        job.setId(4L);
        job.setPullRequest(pullRequest);
        job.setStatus(JobStatus.PENDING);
        job.setAttempts(0);
        return job;
    }

    private record Fixture(
            ReviewJob job,
            ReviewJobWorker worker,
            MockRestServiceServer githubServer,
            MockRestServiceServer groqServer,
            List<ReviewResult> persistedResults,
            List<ReviewComment> persistedComments) {
    }

    private static final class NoopTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
