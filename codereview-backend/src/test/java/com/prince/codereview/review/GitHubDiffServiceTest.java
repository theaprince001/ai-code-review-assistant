package com.prince.codereview.review;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GitHubDiffServiceTest {

    private static final String TEST_TOKEN = "test-github-token";

    private MockRestServiceServer server;
    private GitHubDiffService service;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://github.test");
        server = MockRestServiceServer.bindTo(builder).build();
        service = new GitHubDiffService(builder.build());
    }

    @Test
    void extractsPatchesAndSourceAtThePullRequestHead() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-github-token"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Main.java","status":"modified","additions":2,"deletions":1,
                          "patch":"@@ -1 +1,2 @@\\n-old\\n+new\\n+extra"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/contents/src/Main.java?ref=head-sha"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Accept", "application/vnd.github.raw+json"))
                .andExpect(header("Authorization", "Bearer test-github-token"))
                .andRespond(withSuccess("class Main {\n  void run() {}\n}\n", MediaType.TEXT_PLAIN));
        expectPullRequest();

        List<ChangedFile> files = service.extractDiff("acme/widget", 42, TEST_TOKEN);

        assertThat(files).containsExactly(new ChangedFile(
                "src/Main.java", "modified", 2, 1,
                "@@ -1 +1,2 @@\n-old\n+new\n+extra",
                "class Main {\n  void run() {}\n}\n"));
        server.verify();
    }

    @Test
    void retrievesRenamedFilesFromTheirNewPathAtTheReviewedHead() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/NewName.java","status":"renamed","additions":1,"deletions":1,
                          "patch":"@@ -1 +1 @@\\n-oldName\\n+newName"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/contents/src/NewName.java?ref=head-sha"))
                .andRespond(withSuccess("class NewName {}", MediaType.TEXT_PLAIN));
        expectPullRequest();

        assertThat(service.extractDiff("acme/widget", 42, TEST_TOKEN)).singleElement().satisfies(file -> {
            assertThat(file.path()).isEqualTo("src/NewName.java");
            assertThat(file.status()).isEqualTo("renamed");
            assertThat(file.sourceContent()).isEqualTo("class NewName {}");
        });
        server.verify();
    }

    @Test
    void skipsSourceLookupForDeletedFiles() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Removed.java","status":"removed","additions":0,"deletions":8}]
                        """, MediaType.APPLICATION_JSON));
        expectPullRequest();

        List<ChangedFile> files = service.extractDiff("acme/widget", 42, TEST_TOKEN);

        assertThat(files).singleElement().satisfies(file -> {
            assertThat(file.path()).isEqualTo("src/Removed.java");
            assertThat(file.status()).isEqualTo("removed");
            assertThat(file.patch()).isNull();
            assertThat(file.sourceContent()).isNull();
        });
        server.verify();
    }

    @Test
    void returnsEmptyWhenPullRequestHasNoChangedFiles() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        expectPullRequest();

        assertThat(service.extractDiff("acme/widget", 42, TEST_TOKEN)).isEmpty();
        server.verify();
    }

    @Test
    void paginatesChangedFilesUpToGitHubEndpointLimit() {
        expectPullRequest();
        String firstPage = IntStream.range(0, 100)
                .mapToObj(index -> "{\"filename\":\"deleted/File" + index
                        + ".java\",\"status\":\"removed\",\"additions\":0,\"deletions\":1}")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess(firstPage, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=2"))
                .andRespond(withSuccess("""
                        [{"filename":"deleted/Last.java","status":"removed","additions":0,"deletions":1}]
                        """, MediaType.APPLICATION_JSON));
        expectPullRequest();

        List<ChangedFile> files = service.extractDiff("acme/widget", 42, TEST_TOKEN);

        assertThat(files).hasSize(101);
        assertThat(files.get(100).path()).isEqualTo("deleted/Last.java");
        server.verify();
    }

    @Test
    void stopsAtTheMaximumThirtyPages() {
        expectPullRequest();
        String page = IntStream.range(0, 100)
                .mapToObj(index -> "{\"filename\":\"deleted/File" + index
                        + ".java\",\"status\":\"removed\",\"additions\":0,\"deletions\":1}")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        for (int pageNumber = 1; pageNumber <= 30; pageNumber++) {
            server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page="
                            + pageNumber))
                    .andRespond(withSuccess(page, MediaType.APPLICATION_JSON));
        }
        expectPullRequest();

        assertThat(service.extractDiff("acme/widget", 42, TEST_TOKEN)).hasSize(3_000);
        server.verify();
    }

    @Test
    void rejectsPullRequestResponsesWithoutHeadSha() {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("head SHA");
        server.verify();
    }

    @Test
    void rejectsARevisionThatChangesWhileDiffAndSourceAreBeingExtracted() {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess("{\"head\":{\"sha\":\"old-sha\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withSuccess("{\"head\":{\"sha\":\"new-sha\"}}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractPullRequestDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("changed while its diff was being extracted");
        server.verify();
    }

    @Test
    void rejectsMalformedPullRequestFileResponses() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid pull request files response");
        server.verify();
    }

    @Test
    void rejectsChangedFileEntriesWithWrongFieldTypes() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":42,"status":"modified","additions":1,"deletions":0}]
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid changed file entry");
        server.verify();
    }

    @Test
    void rejectsNegativeGitHubChangeCounts() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Main.java","status":"modified","additions":-1,"deletions":0}]
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid changed file entry");
        server.verify();
    }

    @Test
    void rejectsChangedFilesWhenGitHubOmitsOrTruncatesARequiredPatch() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Missing.java","status":"modified","additions":1,"deletions":0}]
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("incomplete changed-file patch");
        server.verify();

        RestClient.Builder secondBuilder = RestClient.builder().baseUrl("https://github.test");
        server = MockRestServiceServer.bindTo(secondBuilder).build();
        service = new GitHubDiffService(secondBuilder.build());
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Truncated.java","status":"modified","additions":2,"deletions":1,
                          "patch":"@@ -1 +1 @@\\n-old\\n+new"}]
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("incomplete changed-file patch");
        server.verify();
    }

    @Test
    void rejectsGitHubPathsThatCouldEscapeTheRepository() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"../outside.java","status":"modified","additions":1,"deletions":0}]
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid changed file path");
        server.verify();
    }

    @Test
    void skipsSourceAnalysisWhenGitHubReturnsAnOversizedFile() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Large.java","status":"modified","additions":1,"deletions":0,
                          "patch":"@@ -0,0 +1 @@\\n+large"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/contents/src/Large.java?ref=head-sha"))
                .andRespond(withSuccess("x".repeat(1_048_577), MediaType.TEXT_PLAIN));
        expectPullRequest();

        List<ChangedFile> files = service.extractDiff("acme/widget", 42, TEST_TOKEN);

        assertThat(files).singleElement().satisfies(file -> {
            assertThat(file.hasPatch()).isTrue();
            assertThat(file.sourceContent()).isNull();
        });
        server.verify();
    }

    @Test
    void reportsRawSourceEndpointFailuresWithoutExposingTheResponseBody() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Main.java","status":"modified","additions":1,"deletions":0,
                          "patch":"@@ -0,0 +1 @@\\n+new"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/contents/src/Main.java?ref=head-sha"))
                .andRespond(withServerError().body("sensitive source detail"));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessage("GitHub source request failed with HTTP 500")
                .hasMessageNotContaining("sensitive source detail");
        server.verify();
    }

    @Test
    void reportsRawSourceTimeouts() {
        expectPullRequest();
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42/files?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"filename":"src/Main.java","status":"modified","additions":1,"deletions":0,
                          "patch":"@@ -0,0 +1 @@\\n+new"}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://github.test/repos/acme/widget/contents/src/Main.java?ref=head-sha"))
                .andRespond(withException(new SocketTimeoutException("timeout")));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("source request failed because of a network error or timeout");
        server.verify();
    }

    @Test
    void rejectsInvalidRepositoryAndPullRequestInputsWithoutMakingRequests() {
        assertThatThrownBy(() -> service.extractDiff("acme/widget/extra", 42, TEST_TOKEN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.extractDiff("acme/widget", 0, TEST_TOKEN))
                .isInstanceOf(IllegalArgumentException.class);
        server.verify();
    }

    @Test
    void mapsGitHubServerFailuresWithoutIncludingResponseBodies() {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withServerError().body("sensitive server detail"));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessage("GitHub API request failed with HTTP 500")
                .hasMessageNotContaining("sensitive server detail");
        server.verify();
    }

    @Test
    void mapsGitHubTimeoutsToAProviderError() {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andRespond(withException(new SocketTimeoutException("timeout")));

        assertThatThrownBy(() -> service.extractDiff("acme/widget", 42, TEST_TOKEN))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("network error or timeout");
        server.verify();
    }

    private void expectPullRequest() {
        server.expect(requestTo("https://github.test/repos/acme/widget/pulls/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"head\":{\"sha\":\"head-sha\"}}", MediaType.APPLICATION_JSON));
    }
}
