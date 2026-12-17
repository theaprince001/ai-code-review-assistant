package com.prince.codereview.review;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;

@Component
public class ProcessSemgrepCommandRunner implements SemgrepCommandRunner {

    private static final int MAX_OUTPUT_BYTES = 5 * 1024 * 1024;
    private static final long PROCESS_WAIT_SLICE_MILLIS = 25;
    private static final Pattern SENSITIVE_ENVIRONMENT_VARIABLE = Pattern.compile(
            "(?i).*(PASSWORD|PASSWD|PASS|PWD|SECRET|TOKEN|_PAT(?:_|$)|API_KEY|ACCESS_KEY|PRIVATE_KEY|"
                    + "CREDENTIAL|AUTH|ENCRYPTION_KEY|DATABASE_URL|DB_URL|DATABASE_USERNAME|DB_USERNAME).*");
    private final List<String> commandPrefix;

    @Autowired
    public ProcessSemgrepCommandRunner(@Value("${semgrep.command:semgrep}") String command) {
        this(List.of(command));
    }

    ProcessSemgrepCommandRunner(List<String> commandPrefix) {
        if (commandPrefix.isEmpty()) {
            throw new IllegalArgumentException("Semgrep command is required");
        }
        this.commandPrefix = List.copyOf(commandPrefix);
    }

    @Override
    public ProcessOutput run(List<String> arguments, Path workingDirectory, Duration timeout) {
        Path stdout = null;
        Process process = null;
        try {
            stdout = Files.createTempFile("semgrep-output-", ".json");
            List<String> commandLine = new ArrayList<>(commandPrefix);
            commandLine.addAll(arguments);
            ProcessBuilder processBuilder = new ProcessBuilder(commandLine)
                    .directory(workingDirectory.toFile())
                    .redirectOutput(stdout.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            processBuilder.environment().keySet().removeIf(ProcessSemgrepCommandRunner::isSensitiveEnvironmentVariable);
            process = processBuilder.start();

            waitForProcess(process, stdout, timeout);
            if (Files.size(stdout) > MAX_OUTPUT_BYTES) {
                throw new ReviewIntegrationException("Semgrep output exceeded the supported size limit");
            }
            return new ProcessOutput(process.exitValue(), Files.readString(stdout));
        } catch (InterruptedException exception) {
            if (process != null) {
                terminate(process);
            }
            Thread.currentThread().interrupt();
            throw new ReviewIntegrationException("Semgrep execution was interrupted", exception);
        } catch (IOException exception) {
            throw new ReviewIntegrationException(
                    "Semgrep could not be started or its output could not be read; verify the CLI installation", exception);
        } finally {
            deleteTemporaryFile(stdout);
        }
    }

    private void waitForProcess(Process process, Path stdout, Duration timeout)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (process.isAlive()) {
            if (Files.size(stdout) > MAX_OUTPUT_BYTES) {
                terminate(process);
                throw new ReviewIntegrationException("Semgrep output exceeded the supported size limit");
            }

            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0) {
                terminate(process);
                throw new ReviewIntegrationException("Semgrep exceeded its configured execution timeout");
            }
            long waitNanos = Math.min(remainingNanos,
                    TimeUnit.MILLISECONDS.toNanos(PROCESS_WAIT_SLICE_MILLIS));
            process.waitFor(waitNanos, TimeUnit.NANOSECONDS);
        }
    }

    private void terminate(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private void deleteTemporaryFile(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            throw new ReviewIntegrationException("Unable to remove temporary Semgrep output", exception);
        }
    }

    static boolean isSensitiveEnvironmentVariable(String name) {
        return SENSITIVE_ENVIRONMENT_VARIABLE.matcher(name).matches();
    }
}
