package com.prince.codereview.review;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GitHubFeedbackPublisherTest {

    private static final String SHA = "abcdef0123456789abcdef0123456789abcdef01";
    private static final String PAT = "synthetic-user-level-pat";
    private static final String ENCRYPTION_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private MockRestServiceServer server;
    private GitHubFeedbackPublisher publisher;
    private ReviewPublication review;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://github.test");
        server = MockRestServiceServer.bindTo(builder).build();
        publisher = new GitHubFeedbackPublisher(
                builder.build(), new GitHubPatEncryptionService(ENCRYPTION_KEY));
        String encryptedPat = new GitHubPatEncryptionService(ENCRYPTION_KEY).encrypt(PAT);
        review = new ReviewPublication(7L, 0L, SHA, 2, "Review completed.",
                82, 80, 75, 91, "acme/widget", 42, 501L, "reviewer", encryptedPat, null,
                List.of(new ReviewPublication.Finding(11L, "src/Main.java", 12,
                                "HIGH", "BOTH", "Validate input", "Untrusted input reaches the query.", true, null),
                        new ReviewPublication.Finding(12L, "src/Old.java", null,
                                "MEDIUM", "AI", "Missing line", "This finding has no diff location.", false, null)));
    }

    @Test
    void publishesAHeuristicSummaryAndInlineCommentAtTheReviewedCommit() {
        expectUserAndPullRequest();
        expectIssueComments("[]");
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + PAT))
                .andExpect(header("X-GitHub-Api-Version", "2026-03-10"))
                .andExpect(jsonPath("$.body", containsString("These are backend-calculated heuristics")))
                        .andExpect(jsonPath("$.body", containsString(SHA)))
                        .andExpect(jsonPath("$.body", containsString("Missing line")))
                .andRespond(withSuccess("{\"id\":101}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/reviews"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.commit_id").value(SHA))
                .andExpect(jsonPath("$.event").value("COMMENT"))
                .andExpect(jsonPath("$.comments[0].path").value("src/Main.java"))
                .andExpect(jsonPath("$.comments[0].line").value(12))
                .andExpect(jsonPath("$.comments[0].side").value("RIGHT"))
                .andExpect(jsonPath("$.comments[0].body", containsString("ai-code-review-assistant:result:7:finding:11")))
                .andRespond(withSuccess("{\"id\":201}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"id":202,"body":"<!-- ai-code-review-assistant:result:7:finding:11:sha:abcdef0123456789abcdef0123456789abcdef01 -->",
                          "user":{"login":"reviewer"}}]
                        """, MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);
        Long summaryId = publisher.publishSummary(session, review);
        var inlineIds = publisher.publishInlineComments(session, review);

        assertThat(summaryId).isEqualTo(101L);
        assertThat(inlineIds).containsEntry(11L, 202L).doesNotContainKey(12L);
        assertThat(review.toString()).doesNotContain(review.encryptedPat());
        server.verify();
    }

    @Test
    void reconcilesACommentCreatedBeforeThePostResponseWasLost() {
        expectUserAndPullRequest();
        expectIssueComments("[]");
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments"))
                .andRespond(withException(new SocketTimeoutException("simulated lost response")));
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"id":909,"body":"<!-- ai-code-review-assistant:result:7:sha:abcdef0123456789abcdef0123456789abcdef01 -->",
                          "user":{"login":"reviewer"}}]
                        """, MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);
        assertThatThrownBy(() -> publisher.publishSummary(session, review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryable()).isTrue());

        assertThat(publisher.publishSummary(session, review)).isEqualTo(909L);
        server.verify();
    }

    @Test
    void reconcilesInlineCommentsCreatedBeforeTheReviewResponseWasLost() {
        expectUserAndPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/reviews"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.commit_id").value(SHA))
                .andRespond(withException(new SocketTimeoutException("simulated lost response")));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"id":808,"body":"<!-- ai-code-review-assistant:result:7:finding:11:sha:%s -->",
                          "user":{"login":"reviewer"}}]
                        """.formatted(SHA), MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);
        assertThatThrownBy(() -> publisher.publishInlineComments(session, review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryable()).isTrue());

        assertThat(publisher.publishInlineComments(session, review)).containsEntry(11L, 808L);
        server.verify();
    }

    @Test
    void doesNotCreateAnInlineCommentForADeletedOrUnchangedLocation() {
        ReviewPublication summaryOnly = new ReviewPublication(7L, 0L, SHA, 2, "Review completed.",
                82, 80, 75, 91, "acme/widget", 42, 501L, "reviewer", review.encryptedPat(), null,
                List.of(new ReviewPublication.Finding(11L, "src/Old.java", 12,
                        "HIGH", "AI", "Not in diff",
                        "API_KEY=example-placeholder; GITHUB_TOKEN=synthetic-token; client_secret=synthetic-secret; "
                                + "Authorization: Bearer synthetic-bearer-token; "
                                + "eyJhbGciOiJub25lIn0.eyJzdWIiOiJzYW1wbGUifQ.signaturebase64abc; "
                                + "jdbc:postgresql://synthetic-user:synthetic-password@localhost/database.",
                        false, null)));
        expectUserAndPullRequest();
        expectIssueComments("[]");
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments"))
                .andExpect(jsonPath("$.body", containsString("REDACTED")))
                .andExpect(jsonPath("$.body", not(containsString("example-placeholder"))))
                .andExpect(jsonPath("$.body", not(containsString("synthetic-token"))))
                .andExpect(jsonPath("$.body", not(containsString("synthetic-secret"))))
                .andExpect(jsonPath("$.body", not(containsString("synthetic-bearer-token"))))
                .andExpect(jsonPath("$.body", not(containsString("eyJhbGci"))))
                .andExpect(jsonPath("$.body", not(containsString("synthetic-password"))))
                .andRespond(withSuccess("{\"id\":102}", MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(summaryOnly);

        assertThat(publisher.publishSummary(session, summaryOnly)).isEqualTo(102L);
        assertThat(publisher.publishInlineComments(session, summaryOnly)).isEmpty();
        server.verify();
    }

    @Test
    void reconcilesOnlyCommentsAuthoredByTheConfiguredPatAccount() {
        expectUserAndPullRequest();
        String marker = "<!-- ai-code-review-assistant:result:7:finding:11:sha:" + SHA + " -->";
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"id":1,"body":"%s","user":{"login":"someone-else"}},
                         {"id":202,"body":"%s","user":{"login":"reviewer"}}]
                        """.formatted(marker, marker), MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);

        assertThat(publisher.publishInlineComments(session, review)).containsEntry(11L, 202L);
        server.verify();
    }

    @Test
    void searchesPaginatedReviewCommentsBeforeCreatingAnyDuplicate() {
        expectUserAndPullRequest();
        String page = IntStream.range(0, 100)
                .mapToObj(index -> "{\"id\":" + (index + 1)
                        + ",\"body\":\"unrelated\",\"user\":{\"login\":\"another-user\"}}")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess(page, MediaType.APPLICATION_JSON));
        String marker = "<!-- ai-code-review-assistant:result:7:finding:11:sha:" + SHA + " -->";
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/comments?per_page=100&page=2"))
                .andRespond(withSuccess("[{\"id\":303,\"body\":\"" + marker
                        + "\",\"user\":{\"login\":\"reviewer\"}}]", MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);

        assertThat(publisher.publishInlineComments(session, review)).containsEntry(11L, 303L);
        server.verify();
    }

    @Test
    void emptyFindingsAreDescribedWithoutClaimingThePullRequestIsDefectFree() {
        ReviewPublication emptyReview = new ReviewPublication(8L, 0L, SHA, 0, "No findings were reported.",
                100, 100, 100, 100, "acme/widget", 42, 501L, "reviewer", review.encryptedPat(), null, List.of());
        expectUserAndPullRequest();
        expectIssueComments("[]");
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments"))
                .andExpect(jsonPath("$.body", containsString("does not guarantee")))
                .andRespond(withSuccess("{\"id\":104}", MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(emptyReview);

        assertThat(publisher.publishSummary(session, emptyReview)).isEqualTo(104L);
        assertThat(publisher.publishInlineComments(session, emptyReview)).isEmpty();
        server.verify();
    }

    @Test
    void malformedCommentListsAreRetryableAndDoNotPublish() {
        expectUserAndPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess("{\"unexpected\":true}", MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);

        assertThatThrownBy(() -> publisher.publishSummary(session, review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryable()).isTrue());
        server.verify();
    }

    @Test
    void marksAChangedHeadAsSupersededBeforePublishingFeedback() {
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withSuccess("{\"id\":501,\"login\":\"reviewer\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess(pullRequestJson("different-sha", "open"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).superseded()).isTrue());
        server.verify();
    }

    @Test
    void detectsARevisionChangeAfterExistingFeedbackWasReconciled() {
        expectUserAndPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess(pullRequestJson("newer-sha", "open"), MediaType.APPLICATION_JSON));

        GitHubFeedbackSession session = publisher.openSession(review);

        assertThatThrownBy(() -> publisher.verifyCurrentRevision(session, review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).superseded()).isTrue());
        server.verify();
    }

    @Test
    void refusesToOpenAFeedbackSessionWithoutAReviewedHeadSha() {
        ReviewPublication legacyReview = new ReviewPublication(
                review.resultId(), review.version(), null, review.changedFileCount(), review.summaryText(),
                review.overallScore(), review.qualityScore(), review.securityScore(), review.maintainabilityScore(),
                review.repositoryFullName(), review.pullRequestNumber(), review.githubUserId(), review.githubUsername(),
                review.encryptedPat(), null, review.findings());

        assertThatThrownBy(() -> publisher.openSession(legacyReview))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessageContaining("reviewed commit SHA is missing")
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryable()).isFalse());
        server.verify();
    }

    @Test
    void treatsClosedPullRequestsAndInvalidCredentialsAsPermanentFailures() {
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withSuccess("{\"id\":501,\"login\":\"reviewer\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess(pullRequestJson(SHA, "closed"), MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("private credential details"));
        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryable()).isFalse());

        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessage("GitHub API returned HTTP 401")
                .hasMessageNotContaining("private credential details");
        server.verify();
    }

    @Test
    void rejectsPullRequestsFromAnotherRepository() {
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withSuccess("{\"id\":501,\"login\":\"reviewer\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess("""
                        {"number":42,"state":"open","base":{"repo":{"full_name":"someone-else/widget"}},
                         "head":{"sha":"%s"}}
                        """.formatted(SHA), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessageContaining("different repository")
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryable()).isFalse());
        server.verify();
    }

    @Test
    void honorsRateLimitHeadersAndRetriesServerFailures() {
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .header("Retry-After", "120")
                        .body("rate limited"));
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("private server detail"));
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).body("secondary rate limit"));
        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> {
                    GitHubFeedbackException failure = (GitHubFeedbackException) error;
                    assertThat(failure.retryable()).isTrue();
                    assertThat(failure.retryAfter()).isEqualTo(Duration.ofSeconds(120));
                });

        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessage("GitHub API returned HTTP 503")
                .hasMessageNotContaining("private server detail");
        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .satisfies(error -> assertThat(((GitHubFeedbackException) error).retryAfter())
                        .isEqualTo(Duration.ofMinutes(1)));
        server.verify();
    }

    @Test
    void classifiesTimeoutsAndMalformedGitHubResponsesWithoutLeakingResponseBodies() {
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withException(new SocketTimeoutException("timeout")));
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/user"))
                .andRespond(withSuccess("{\"id\":502,\"login\":\"reviewer\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessage("GitHub API request timed out or failed");

        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessageContaining("does not belong");
        assertThatThrownBy(() -> publisher.openSession(review))
                .isInstanceOf(GitHubFeedbackException.class)
                .hasMessageContaining("does not belong");
        server.verify();
    }

    private void expectUserAndPullRequest() {
        server.expect(requestTo("https://github.test/user"))
                .andExpect(header("Authorization", "Bearer " + PAT))
                .andRespond(withSuccess("{\"id\":501,\"login\":\"reviewer\"}", MediaType.APPLICATION_JSON));
        expectPullRequest();
    }

    private void expectPullRequest() {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andExpect(header("Authorization", "Bearer " + PAT))
                .andRespond(withSuccess(pullRequestJson(SHA, "open"), MediaType.APPLICATION_JSON));
    }

    private void expectIssueComments(String response) {
        server.expect(requestTo("https://github.test/repos/acme/widget/issues/42/comments?per_page=100&page=1"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    private String pullRequestJson(String sha, String state) {
        return "{\"number\":42,\"state\":\"" + state + "\",\"base\":{\"repo\":{\"full_name\":\"acme/widget\"}},"
                + "\"head\":{\"sha\":\"" + sha + "\"}}";
    }
}
