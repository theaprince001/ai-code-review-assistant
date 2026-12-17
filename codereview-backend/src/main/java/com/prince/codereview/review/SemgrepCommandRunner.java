package com.prince.codereview.review;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

public interface SemgrepCommandRunner {
    ProcessOutput run(List<String> arguments, Path workingDirectory, Duration timeout);

    record ProcessOutput(int exitCode, String standardOutput) {
    }
}
