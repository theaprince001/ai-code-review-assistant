package com.prince.codereview.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class SemgrepStaticAnalysisService {

    private final SemgrepCommandRunner commandRunner;
    private final ObjectMapper objectMapper;
    private final Duration timeout;

    public SemgrepStaticAnalysisService(
            SemgrepCommandRunner commandRunner,
            ObjectMapper objectMapper,
            @Value("${semgrep.timeout-seconds:60}") int timeoutSeconds) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("Semgrep timeout must be positive");
        }
        this.commandRunner = commandRunner;
        this.objectMapper = objectMapper;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    public List<ReviewFinding> analyze(List<ChangedFile> changedFiles) {
        List<ChangedFile> sourceFiles = changedFiles.stream()
                .filter(file -> !"removed".equals(file.status()) && file.hasSourceContent())
                .filter(ChangedFile::hasPatch)
                .toList();
        if (sourceFiles.isEmpty()) {
            return List.of();
        }

        Path workspace = createWorkspace();
        try {
            writeSourceFiles(workspace, sourceFiles);
            List<String> arguments = new ArrayList<>(List.of(
                    "scan", "--config", "p/default", "--json", "--metrics=off"));
            arguments.add(workspace.toAbsolutePath().toString());

            SemgrepCommandRunner.ProcessOutput output = commandRunner.run(arguments, workspace, timeout);
            JsonNode report = parseReport(output.standardOutput());
            if (!report.path("errors").isArray()) {
                throw new ReviewIntegrationException("Semgrep returned an invalid errors field");
            }
            if (!report.path("errors").isEmpty()) {
                throw new ReviewIntegrationException("Semgrep reported scan errors");
            }
            if (output.exitCode() != 0) {
                throw new ReviewIntegrationException("Semgrep exited with status " + output.exitCode());
            }
            Map<String, ChangedFile> sourceFilesByPath = sourceFiles.stream()
                    .collect(Collectors.toMap(ChangedFile::path, file -> file));
            Map<String, Long> sourceLineCounts = sourceFiles.stream()
                    .collect(Collectors.toMap(ChangedFile::path, file -> file.sourceContent().lines().count()));
            Map<String, Set<Integer>> addedLinesByPath = sourceFiles.stream()
                    .collect(Collectors.toMap(ChangedFile::path, file -> DiffLineNumbers.addedLines(file.patch())));
            return parseFindings(report.path("results"), workspace, sourceFilesByPath,
                    sourceLineCounts, addedLinesByPath);
        } finally {
            deleteWorkspace(workspace);
        }
    }

    private Path createWorkspace() {
        try {
            return Files.createTempDirectory("code-review-semgrep-");
        } catch (IOException exception) {
            throw new ReviewIntegrationException("Unable to create a temporary Semgrep workspace", exception);
        }
    }

    private void writeSourceFiles(Path workspace, List<ChangedFile> sourceFiles) {
        for (ChangedFile file : sourceFiles) {
            Path target = safeTarget(workspace, file.path());
            try {
                Files.createDirectories(target.getParent());
                Files.writeString(target, file.sourceContent());
            } catch (IOException exception) {
                throw new ReviewIntegrationException("Unable to prepare changed source files for Semgrep", exception);
            }
        }
    }

    private Path safeTarget(Path workspace, String filePath) {
        if (filePath == null || filePath.isBlank() || filePath.indexOf('\0') >= 0) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file path");
        }
        String portablePath = filePath.replace('\\', '/');
        if (portablePath.startsWith("/") || portablePath.matches("^[A-Za-z]:.*")) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file path");
        }
        Path relative = Path.of(portablePath).normalize();
        Path target = workspace.resolve(relative).normalize();
        if (relative.isAbsolute() || relative.startsWith("..") || !target.startsWith(workspace)) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file path");
        }
        return target;
    }

    private JsonNode parseReport(String json) {
        try {
            JsonNode report = objectMapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(json);
            if (report == null || !report.isObject() || !report.path("results").isArray()) {
                throw new ReviewIntegrationException("Semgrep returned invalid JSON output");
            }
            return report;
        } catch (JsonProcessingException exception) {
            throw new ReviewIntegrationException("Semgrep returned invalid JSON output", exception);
        }
    }

    private List<ReviewFinding> parseFindings(
            JsonNode results,
            Path workspace,
            Map<String, ChangedFile> sourceFilesByPath,
            Map<String, Long> sourceLineCounts,
            Map<String, Set<Integer>> addedLinesByPath) {
        List<ReviewFinding> findings = new ArrayList<>();
        for (JsonNode result : results) {
            JsonNode pathNode = result.path("path");
            JsonNode ruleIdNode = result.path("check_id");
            JsonNode extra = result.path("extra");
            JsonNode messageNode = extra.path("message");
            JsonNode severityNode = extra.path("severity");
            JsonNode metadataNode = extra.path("metadata");
            JsonNode categoryNode = metadataNode.path("category");
            JsonNode lineNode = result.path("start").path("line");
            JsonNode endLineNode = result.path("end").path("line");
            if (!result.isObject() || !pathNode.isTextual() || !ruleIdNode.isTextual()
                    || !extra.isObject() || !messageNode.isTextual() || !severityNode.isTextual()
                    || (!metadataNode.isMissingNode() && !metadataNode.isNull() && !metadataNode.isObject())
                    || (metadataNode.isObject() && !categoryNode.isMissingNode()
                    && !categoryNode.isNull() && !categoryNode.isTextual())
                    || !lineNode.isIntegralNumber() || !lineNode.canConvertToInt()
                    || (!endLineNode.isMissingNode()
                    && (!endLineNode.isIntegralNumber() || !endLineNode.canConvertToInt()))) {
                throw new ReviewIntegrationException("Semgrep returned an invalid finding");
            }

            String path = normalizeResultPath(pathNode.asText(), workspace);
            ChangedFile sourceFile = path == null ? null : sourceFilesByPath.get(path);
            if (sourceFile == null) {
                throw new ReviewIntegrationException("Semgrep returned a finding for an unexpected file");
            }
            String message = messageNode.asText();
            String ruleId = ruleIdNode.asText();
            int line = lineNode.asInt();
            int endLine = endLineNode.isMissingNode() ? line : endLineNode.asInt();
            if (message.isBlank() || ruleId.isBlank() || line <= 0
                    || endLine < line || endLine > sourceLineCounts.get(path)) {
                throw new ReviewIntegrationException("Semgrep returned an invalid finding");
            }
            if (addedLinesByPath.getOrDefault(path, Set.of()).stream()
                    .noneMatch(changedLine -> changedLine >= line && changedLine <= endLine)) {
                continue;
            }
            findings.add(new ReviewFinding(
                    path,
                    line,
                    mapSeverity(severityNode.asText()),
                    ruleId,
                    message,
                    ReviewFinding.Source.STATIC_ANALYSIS,
                    mapCategory(categoryNode)));
        }
        return List.copyOf(findings);
    }

    private String normalizeResultPath(String resultPath, Path workspace) {
        if (resultPath == null || resultPath.isBlank()) {
            return null;
        }
        Path path;
        try {
            path = Path.of(resultPath);
        } catch (InvalidPathException exception) {
            throw new ReviewIntegrationException("Semgrep returned an invalid finding path", exception);
        }
        if (path.isAbsolute()) {
            Path normalizedPath = path.normalize();
            if (!normalizedPath.startsWith(workspace.normalize())) {
                return null;
            }
            path = workspace.relativize(normalizedPath);
        }
        String normalized = path.normalize().toString().replace('\\', '/');
        if (normalized.startsWith("../") || normalized.equals("..")) {
            return null;
        }
        return normalized;
    }

    private ReviewFinding.Severity mapSeverity(String value) {
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> ReviewFinding.Severity.CRITICAL;
            case "ERROR", "HIGH" -> ReviewFinding.Severity.HIGH;
            case "WARNING", "MEDIUM" -> ReviewFinding.Severity.MEDIUM;
            case "INFO", "LOW" -> ReviewFinding.Severity.LOW;
            default -> throw new ReviewIntegrationException("Semgrep returned an unsupported finding severity");
        };
    }

    private ReviewFinding.Category mapCategory(JsonNode value) {
        if (!value.isTextual()) {
            return ReviewFinding.Category.CODE_QUALITY;
        }
        return switch (value.asText().toLowerCase(Locale.ROOT)) {
            case "security" -> ReviewFinding.Category.SECURITY;
            case "maintainability" -> ReviewFinding.Category.MAINTAINABILITY;
            default -> ReviewFinding.Category.CODE_QUALITY;
        };
    }

    private void deleteWorkspace(Path workspace) {
        try (Stream<Path> paths = Files.walk(workspace)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException exception) {
            throw new ReviewIntegrationException("Unable to clean the temporary Semgrep workspace", exception);
        }
    }
}
