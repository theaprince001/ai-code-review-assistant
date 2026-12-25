package com.prince.codereview.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemgrepStaticAnalysisServiceTest {

    private FakeCommandRunner commandRunner;
    private SemgrepStaticAnalysisService service;

    @BeforeEach
    void setUp() {
        commandRunner = new FakeCommandRunner();
        service = new SemgrepStaticAnalysisService(commandRunner, new ObjectMapper(), 60);
    }

    @Test
    void normalizesSemgrepFindingsForChangedSourceFiles() {
        commandRunner.handler = invocation -> {
            assertThat(invocation.arguments()).contains("scan", "--config", "p/default", "--json", "--metrics=off");
            assertThat(invocation.arguments()).hasSize(6);
            assertThat(invocation.arguments().getLast())
                    .isEqualTo(invocation.workingDirectory().toAbsolutePath().toString());
            try {
                assertThat(Files.readString(invocation.workingDirectory().resolve("src/Main.java")))
                        .isEqualTo(changedSource().sourceContent());
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
            return output(0, """
                    {"results":[{"check_id":"java.lang.security.audit",
                      "path":"src/Main.java","start":{"line":7},
                      "extra":{"severity":"ERROR","message":"Unsanitized query input."}}],
                     "errors":[]}
                    """);
        };

        List<ReviewFinding> findings = service.analyze(List.of(changedSource()));

        assertThat(findings).containsExactly(new ReviewFinding(
                "src/Main.java", 7, ReviewFinding.Severity.HIGH,
                "java.lang.security.audit", "Unsanitized query input.",
                ReviewFinding.Source.STATIC_ANALYSIS));
        assertThat(commandRunner.invocations).hasSize(1);
        assertThat(commandRunner.invocations.getFirst().timeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void scansManyChangedFilesThroughOneWorkspaceArgument() {
        List<ChangedFile> changedFiles = IntStream.range(0, 2_000)
                .mapToObj(index -> new ChangedFile(
                        "src/File" + index + ".java", "modified", 1, 0, "patch", "class File {}"))
                .toList();
        commandRunner.handler = invocation -> {
            assertThat(invocation.arguments()).hasSize(6);
            assertThat(invocation.arguments().getLast())
                    .isEqualTo(invocation.workingDirectory().toAbsolutePath().toString());
            try (var files = Files.walk(invocation.workingDirectory())) {
                assertThat(files.filter(Files::isRegularFile).count()).isEqualTo(2_000);
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
            return output(0, "{\"results\":[],\"errors\":[]}");
        };

        assertThat(service.analyze(changedFiles)).isEmpty();
    }

    @Test
    void mapsWarningsAndSkipsDeletedOrUnavailableSourceFiles() {
        commandRunner.handler = invocation -> output(0, """
                {"results":[{"check_id":"style.rule","path":"src/Main.java",
                  "start":{"line":1},"extra":{"severity":"WARNING","message":"Review this."}}],
                 "errors":[]}
                """);

        List<ReviewFinding> findings = service.analyze(List.of(
                changedSource(),
                new ChangedFile("deleted/Old.java", "removed", 0, 10, null, null),
                new ChangedFile("binary/image.png", "modified", 1, 0, null, null)));

        assertThat(findings).singleElement().satisfies(finding ->
                assertThat(finding.severity()).isEqualTo(ReviewFinding.Severity.MEDIUM));
        assertThat(commandRunner.invocations).hasSize(1);
    }

    @Test
    void filtersFindingsOutsideTheDiffButKeepsFindingsWhoseRangeIncludesAnAddedLine() {
        ChangedFile file = new ChangedFile("src/Main.java", "modified", 1, 0,
                "@@ -1,1 +1,2 @@\n class Main {\n+String query = input;",
                "class Main {\nString query = input;\n}");
        commandRunner.handler = invocation -> output(0, """
                {"results":[
                  {"check_id":"existing.rule","path":"src/Main.java","start":{"line":1},"end":{"line":1},
                   "extra":{"severity":"ERROR","message":"Existing unchanged issue."}},
                  {"check_id":"changed.range.rule","path":"src/Main.java","start":{"line":1},"end":{"line":2},
                   "extra":{"severity":"ERROR","message":"Finding range includes the added line."}}],
                 "errors":[]}
                """);

        List<ReviewFinding> findings = service.analyze(List.of(file));

        assertThat(findings).singleElement().satisfies(finding -> {
            assertThat(finding.title()).isEqualTo("changed.range.rule");
            assertThat(finding.lineNumber()).isEqualTo(1);
        });
    }

    @Test
    void doesNotAttributeAnUnchangedFindingToADeletedLineWithoutAChangedLineMatch() {
        ChangedFile file = new ChangedFile("src/Main.java", "modified", 0, 1,
                "@@ -1,2 +1 @@\n-if (value == null) {\n return value.length();",
                "return value.length();");
        commandRunner.handler = invocation -> output(0, """
                {"results":[{"check_id":"null.dereference","path":"src/Main.java",
                  "start":{"line":1},"end":{"line":1},
                  "extra":{"severity":"ERROR","message":"Value may be null."}}],"errors":[]}
                """);

        assertThat(service.analyze(List.of(file))).isEmpty();
    }

    @Test
    void classifiesSemgrepFindingsUsingRuleMetadata() {
        commandRunner.handler = invocation -> output(0, """
                {"results":[
                  {"check_id":"security.rule","path":"src/Main.java","start":{"line":1},
                   "extra":{"severity":"ERROR","message":"Unsafe operation.",
                            "metadata":{"category":"security"}}},
                  {"check_id":"maintainability.rule","path":"src/Main.java","start":{"line":2},
                   "extra":{"severity":"WARNING","message":"Hard to maintain.",
                            "metadata":{"category":"maintainability"}}}],
                 "errors":[]}
                """);

        List<ReviewFinding> findings = service.analyze(List.of(changedSource()));

        assertThat(findings).extracting(ReviewFinding::category)
                .containsExactly(ReviewFinding.Category.SECURITY, ReviewFinding.Category.MAINTAINABILITY);
    }

    @Test
    void skipsSemgrepWhenThereAreNoScannableFiles() {
        assertThat(service.analyze(List.of(
                new ChangedFile("deleted/Old.java", "removed", 0, 10, null, null),
                new ChangedFile("binary/image.png", "modified", 1, 0, null, null))))
                .isEmpty();
        assertThat(commandRunner.invocations).isEmpty();
    }

    @Test
    void rejectsInvalidSemgrepJsonAndReportedScanErrors() {
        commandRunner.handler = invocation -> output(0, "not-json");
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid JSON");

        commandRunner.handler = invocation -> output(0, "{\"results\":[],\"errors\":[]} trailing");
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid JSON");

        commandRunner.handler = invocation -> output(0, """
                {"results":[{"check_id":"rule","path":"src/Main.java",
                  "start":{"line":1},"extra":{"severity":"ERROR","message":7}}],"errors":[]}
                """);
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid finding");

        commandRunner.handler = invocation -> output(0,
                "{\"results\":[],\"errors\":[{\"message\":\"parse failure\"}]}");
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("scan errors");
    }

    @Test
    void rejectsNonzeroSemgrepExitAndUnexpectedFindingPaths() {
        commandRunner.handler = invocation -> output(2, "{\"results\":[],\"errors\":[]}");
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("status 2");

        commandRunner.handler = invocation -> output(0, """
                {"results":[{"check_id":"rule","path":"../outside.java",
                  "start":{"line":1},"extra":{"severity":"ERROR","message":"issue"}}],
                 "errors":[]}
                """);
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("unexpected file");
    }

    @Test
    void rejectsUnsupportedSemgrepSeverityInsteadOfDowngradingIt() {
        commandRunner.handler = invocation -> output(0, """
                {"results":[{"check_id":"rule","path":"src/Main.java",
                  "start":{"line":1},"extra":{"severity":"URGENT","message":"issue"}}],
                 "errors":[]}
                """);

        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("unsupported finding severity");
    }

    @Test
    void rejectsSemgrepFindingsBeyondTheSourceFileLineCount() {
        commandRunner.handler = invocation -> output(0, """
                {"results":[{"check_id":"rule","path":"src/Main.java",
                  "start":{"line":8},"extra":{"severity":"ERROR","message":"issue"}}],
                 "errors":[]}
                """);

        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid finding");
    }

    @Test
    void rejectsChangedPathsThatCouldEscapeTheTemporaryWorkspace() {
        ChangedFile maliciousPath = new ChangedFile("../../outside.java", "modified", 1, 0, "patch", "source");

        assertThatThrownBy(() -> service.analyze(List.of(maliciousPath)))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid changed file path");
        assertThat(commandRunner.invocations).isEmpty();
    }

    @Test
    void translatesInvalidPathsInSemgrepOutputToAnIntegrationError() throws Exception {
        String invalidPath = "bad" + (char) 0 + "path";
        String json = new ObjectMapper().writeValueAsString(Map.of(
                "results", List.of(Map.of(
                        "check_id", "rule",
                        "path", invalidPath,
                        "start", Map.of("line", 1),
                        "extra", Map.of("severity", "ERROR", "message", "issue"))),
                "errors", List.of()));
        commandRunner.handler = invocation -> output(0, json);

        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("invalid finding path");
    }

    @Test
    void propagatesMissingCliAndTimeoutFailuresFromTheProcessRunner() {
        commandRunner.handler = invocation -> {
            throw new ReviewIntegrationException("Semgrep could not be started");
        };
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("could not be started");

        commandRunner.handler = invocation -> {
            throw new ReviewIntegrationException("Semgrep exceeded its configured execution timeout");
        };
        assertThatThrownBy(() -> service.analyze(List.of(changedSource())))
                .isInstanceOf(ReviewIntegrationException.class)
                .hasMessageContaining("timeout");
    }

    private ChangedFile changedSource() {
        return new ChangedFile("src/Main.java", "added", 7, 0,
                "@@ -0,0 +1,7 @@\n+line 1\n+line 2\n+line 3\n+line 4\n+line 5\n+line 6\n+class Main {}",
                "line 1\nline 2\nline 3\nline 4\nline 5\nline 6\nclass Main {}\n");
    }

    private SemgrepCommandRunner.ProcessOutput output(int exitCode, String json) {
        return new SemgrepCommandRunner.ProcessOutput(exitCode, json);
    }

    private static final class FakeCommandRunner implements SemgrepCommandRunner {
        private final List<Invocation> invocations = new ArrayList<>();
        private Function<Invocation, ProcessOutput> handler = invocation -> output(0, "{\"results\":[],\"errors\":[]}");

        @Override
        public ProcessOutput run(List<String> arguments, Path workingDirectory, Duration timeout) {
            Invocation invocation = new Invocation(arguments, workingDirectory, timeout);
            invocations.add(invocation);
            return handler.apply(invocation);
        }

        private ProcessOutput output(int exitCode, String json) {
            return new ProcessOutput(exitCode, json);
        }
    }

    private record Invocation(List<String> arguments, Path workingDirectory, Duration timeout) {
    }
}
