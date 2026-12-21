package com.prince.codereview.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;

class GroqAIReviewServiceTest {

    private MockRestServiceServer server;
    private RestClient restClient;
    private GroqAIReviewService service;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://groq.test/openai/v1");
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        service = new GroqAIReviewService(restClient, new ObjectMapper(), "test-groq-key", "test-model");
    }

    @Test
    void requestsJsonModeAndParsesStructuredFindings() {
        expectCompletion(validCompletion("""
                {"findings":[{"filePath":"src/Main.java","lineNumber":4,"severity":"HIGH",
                "category":"SECURITY","title":"Unsafe query","description":"The query concatenates untrusted input."}]}
                """));

        List<ReviewFinding> findings = service.review(List.of(changedFile()));

        assertThat(findings).containsExactly(new ReviewFinding(
                "src/Main.java", 4, ReviewFinding.Severity.HIGH,
                "Unsafe query", "The query concatenates untrusted input.", ReviewFinding.Source.AI,
                ReviewFinding.Category.SECURITY));
        server.verify();
    }

    @Test
    void acceptsAnEmptyFindingsArray() {
        expectCompletion(validCompletion("{\"findings\":[]}"));

        assertThat(service.review(List.of(changedFile()))).isEmpty();
        server.verify();
    }

    @Test
    void doesNotCallGroqWhenNoFileHasAPatch() {
        ChangedFile binaryFile = new ChangedFile("image.png", "modified", 1, 0, null, null);

        assertThat(service.review(List.of(binaryFile))).isEmpty();
        server.verify();
    }

    @Test
    void rejectsInvalidJson() {
        expectCompletion(validCompletion("not-json"));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid JSON");
        server.verify();
    }

    @Test
    void rejectsTrailingJsonAndWrongFieldTypes() {
        expectCompletion(validCompletion("{\"findings\":[]} trailing"));
        expectCompletion(validCompletion("{\"findings\":[{\"filePath\":\"src/Main.java\","
                + "\"lineNumber\":1,\"severity\":\"HIGH\",\"title\":7,\"description\":\"d\"}]}"));
        expectCompletion(validCompletion("{\"findings\":[{\"filePath\":\"src/Main.java\","
                + "\"lineNumber\":5,\"severity\":\"HIGH\",\"title\":\"x\",\"description\":\"d\"}]}"));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid JSON");

        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid review finding");

        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid review finding");
        server.verify();
    }

    @Test
    void rejectsFindingsForFilesOutsideTheDiff() {
        expectCompletion(validCompletion("{\"findings\":[{\"filePath\":\"other.java\","
                + "\"lineNumber\":1,\"severity\":\"HIGH\",\"title\":\"x\",\"description\":\"y\"}]}"));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid review finding");
        server.verify();
    }

    @Test
    void rejectsUnsupportedSeverities() {
        expectCompletion(validCompletion("{\"findings\":[{\"filePath\":\"src/Main.java\","
                + "\"lineNumber\":1,\"severity\":\"URGENT\",\"category\":\"SECURITY\","
                + "\"title\":\"x\",\"description\":\"y\"}]}"));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("unsupported finding severity");
        server.verify();
    }

    @Test
    void rejectsMissingOrUnsupportedCategories() {
        expectCompletion(validCompletion("{\"findings\":[{\"filePath\":\"src/Main.java\","
                + "\"lineNumber\":1,\"severity\":\"HIGH\",\"title\":\"x\",\"description\":\"y\"}]}"));
        expectCompletion(validCompletion("{\"findings\":[{\"filePath\":\"src/Main.java\","
                + "\"lineNumber\":1,\"severity\":\"HIGH\",\"category\":\"PERFORMANCE\","
                + "\"title\":\"x\",\"description\":\"y\"}]}"));

        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid review finding");
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("unsupported finding category");
        server.verify();
    }

    @Test
    void rejectsResponsesWithoutFindingsArray() {
        expectCompletion(validCompletion("{}"));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("findings array");
        server.verify();
    }

    @Test
    void failsClearlyWhenRequiredGroqSettingsAreMissing() {
        GroqAIReviewService unconfigured = new GroqAIReviewService(
                restClient,
                new ObjectMapper(), "", "");

        assertThatThrownBy(() -> unconfigured.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("GROQ_API_KEY");
        server.verify();
    }

    @Test
    void failsClearlyWhenTheGroqModelIsMissing() {
        GroqAIReviewService unconfigured = new GroqAIReviewService(
                restClient, new ObjectMapper(), "test-groq-key", "");

        assertThatThrownBy(() -> unconfigured.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("GROQ_MODEL");
        server.verify();
    }

    @Test
    void translatesGroqServerErrorsWithoutExposingResponseBodies() {
        server.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                .andRespond(withServerError().body("sensitive provider detail"));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessage("Groq API request failed with HTTP 500")
                .hasMessageNotContaining("sensitive provider detail");
        server.verify();
    }

    @Test
    void translatesGroqTimeouts() {
        server.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                .andRespond(withException(new SocketTimeoutException("timeout")));
        assertThatThrownBy(() -> service.review(List.of(changedFile())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("network error or timeout");
        server.verify();
    }

    private void expectCompletion(String content) {
        server.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                .andExpect(method(POST))
                .andExpect(header("Authorization", "Bearer test-groq-key"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.response_format.type").value("json_object"))
                .andRespond(withSuccess(content, MediaType.APPLICATION_JSON));
    }

    private ChangedFile changedFile() {
        return new ChangedFile("src/Main.java", "modified", 1, 1, "@@ -1 +1 @@\n-foo\n+bar",
                "class Main {\n  void run() {}\n  void stop() {}\n}\n");
    }

    private String validCompletion(String content) {
        return "{\"choices\":[{\"message\":{\"content\":"
                + new ObjectMapper().valueToTree(content).toString() + "}}]}";
    }
}
