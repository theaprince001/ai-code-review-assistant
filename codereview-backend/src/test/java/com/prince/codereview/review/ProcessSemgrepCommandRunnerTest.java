package com.prince.codereview.review;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProcessSemgrepCommandRunnerTest {

    @Test
    void identifiesSensitiveEnvironmentVariablesForSemgrepIsolation() {
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("GROQ_API_KEY")).isTrue();
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("GITHUB_TOKEN")).isTrue();
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("DB_PASSWORD")).isTrue();
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("MYSQL_PWD")).isTrue();
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("REDISCLI_AUTH")).isTrue();
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("PATH")).isFalse();
        assertThat(ProcessSemgrepCommandRunner.isSensitiveEnvironmentVariable("JAVA_HOME")).isFalse();
    }

    @Test
    void capturesCliJsonOutputAndExitStatus() throws Exception {
        Path workspace = Files.createTempDirectory("semgrep-runner-test-");
        try {
            SemgrepCommandRunner runner = new ProcessSemgrepCommandRunner(fakeCommand("json"));

            SemgrepCommandRunner.ProcessOutput output = runner.run(
                    List.of("scan", "--json"), workspace, Duration.ofSeconds(5));

            assertThat(output.exitCode()).isZero();
            assertThat(output.standardOutput()).isEqualTo("{\"results\":[],\"errors\":[]}");
        } finally {
            Files.deleteIfExists(workspace);
        }
    }

    @Test
    void stopsSemgrepWhenItsOutputExceedsTheSupportedLimit() throws Exception {
        Path workspace = Files.createTempDirectory("semgrep-output-limit-test-");
        try {
            SemgrepCommandRunner runner = new ProcessSemgrepCommandRunner(fakeCommand("large-output"));

            assertThatThrownBy(() -> runner.run(List.of("scan"), workspace, Duration.ofSeconds(5)))
                    .isInstanceOf(ReviewIntegrationException.class)
                    .hasMessageContaining("output exceeded the supported size limit");
            try (var files = Files.list(workspace)) {
                assertThat(files).isEmpty();
            }
        } finally {
            Files.deleteIfExists(workspace);
        }
    }

    @Test
    void killsCliWhenExecutionExceedsTimeout() throws Exception {
        Path workspace = Files.createTempDirectory("semgrep-timeout-test-");
        try {
            SemgrepCommandRunner runner = new ProcessSemgrepCommandRunner(fakeCommand("sleep"));

            assertThatThrownBy(() -> runner.run(List.of("scan"), workspace, Duration.ofMillis(100)))
                    .isInstanceOf(ReviewIntegrationException.class)
                    .hasMessageContaining("timeout");
        } finally {
            Files.deleteIfExists(workspace);
        }
    }

    @Test
    void reportsAnUnavailableSemgrepExecutable() throws Exception {
        Path workspace = Files.createTempDirectory("semgrep-missing-test-");
        try {
            SemgrepCommandRunner runner = new ProcessSemgrepCommandRunner(
                    List.of("semgrep-executable-that-does-not-exist"));

            assertThatThrownBy(() -> runner.run(List.of("scan"), workspace, Duration.ofSeconds(1)))
                    .isInstanceOf(ReviewIntegrationException.class)
                    .hasMessageContaining("verify the CLI installation");
        } finally {
            Files.deleteIfExists(workspace);
        }
    }

    private List<String> fakeCommand(String mode) {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java").toString();
        return List.of(javaExecutable, "-cp", System.getProperty("java.class.path"),
                SemgrepFakeCli.class.getName(), mode);
    }
}
