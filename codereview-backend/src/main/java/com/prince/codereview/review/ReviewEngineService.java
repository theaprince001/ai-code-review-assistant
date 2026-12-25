package com.prince.codereview.review;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static com.prince.codereview.review.ReviewFinding.Category;
import static com.prince.codereview.review.ReviewFinding.Severity;
import static com.prince.codereview.review.ReviewFinding.Source;

@Service
public class ReviewEngineService {

    private static final int MAX_PATH_LENGTH = 1024;
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final int MAX_RISK_ENTRIES = 10;
    private static final int MAX_PERSISTED_TEXT_LENGTH = 4000;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    public ReviewEngineResult evaluate(ReviewPipelineResult pipelineResult) {
        if (pipelineResult == null) {
            throw new IllegalArgumentException("Review pipeline result is required");
        }

        Map<FindingKey, ReviewFinding> merged = new HashMap<>();
        MergeCounts counts = new MergeCounts();
        mergeFindings(pipelineResult.staticFindings(), Source.STATIC_ANALYSIS, merged, counts);
        mergeFindings(pipelineResult.aiFindings(), Source.AI, merged, counts);

        List<ReviewFinding> findings = merged.values().stream()
                .sorted(FINDING_ORDER)
                .toList();
        int qualityScore = calculateScore(findings, null);
        int securityScore = calculateScore(findings, Category.SECURITY);
        int maintainabilityScore = calculateScore(findings, Category.MAINTAINABILITY);
        int overallScore = (qualityScore + securityScore + maintainabilityScore + 1) / 3;
        Set<ReviewEngineResult.FindingLocation> inlineLocations = findInlineLocations(pipelineResult, findings);

        return new ReviewEngineResult(
                pipelineResult.reviewedHeadSha(),
                pipelineResult.changedFiles().size(),
                findings,
                overallScore,
                qualityScore,
                securityScore,
                maintainabilityScore,
                buildSummary(pipelineResult.changedFiles(), findings, overallScore,
                        qualityScore, securityScore, maintainabilityScore, counts),
                buildRisks(findings, pipelineResult.changedFiles()),
                inlineLocations);
    }

    private Set<ReviewEngineResult.FindingLocation> findInlineLocations(
            ReviewPipelineResult pipelineResult,
            List<ReviewFinding> findings) {
        Map<String, Set<Integer>> changedLines = new HashMap<>();
        for (ChangedFile file : pipelineResult.changedFiles()) {
            if (file.patch() == null || "removed".equalsIgnoreCase(file.status())) {
                continue;
            }
            changedLines.put(file.path(), DiffLineNumbers.newSideLines(file.patch()));
        }

        Set<ReviewEngineResult.FindingLocation> locations = new HashSet<>();
        for (ReviewFinding finding : findings) {
            if (finding.lineNumber() != null
                    && changedLines.getOrDefault(finding.filePath(), Set.of()).contains(finding.lineNumber())) {
                locations.add(new ReviewEngineResult.FindingLocation(finding.filePath(), finding.lineNumber()));
            }
        }
        return locations;
    }

    private void mergeFindings(
            List<ReviewFinding> sourceFindings,
            Source expectedSource,
            Map<FindingKey, ReviewFinding> merged,
            MergeCounts counts) {
        for (ReviewFinding rawFinding : sourceFindings) {
            ReviewFinding finding = normalize(rawFinding, expectedSource);
            FindingKey key = new FindingKey(
                    finding.filePath(),
                    finding.lineNumber(),
                    finding.title().toLowerCase(Locale.ROOT),
                    finding.description().toLowerCase(Locale.ROOT));
            ReviewFinding existing = merged.get(key);
            if (existing == null) {
                merged.put(key, finding);
                continue;
            }

            countDuplicate(existing, finding, counts);
            merged.put(key, merge(existing, finding));
        }
    }

    private void countDuplicate(ReviewFinding existing, ReviewFinding finding, MergeCounts counts) {
        counts.duplicates++;
        if (existing.severity() != finding.severity() || existing.category() != finding.category()) {
            counts.conflictingClassifications++;
        }
    }

    private ReviewFinding normalize(ReviewFinding finding, Source expectedSource) {
        if (finding == null || finding.severity() == null || finding.category() == null
                || finding.source() != expectedSource) {
            throw new IllegalArgumentException("Review pipeline contained an invalid finding");
        }

        String path = normalizePath(finding.filePath());
        String title = normalizeText(finding.title());
        String description = normalizeText(finding.description());
        if (title.isEmpty() || title.length() > MAX_TITLE_LENGTH
                || description.isEmpty() || description.length() > MAX_DESCRIPTION_LENGTH
                || (finding.lineNumber() != null && finding.lineNumber() <= 0)) {
            throw new IllegalArgumentException("Review pipeline contained an invalid finding");
        }
        return new ReviewFinding(path, finding.lineNumber(), finding.severity(), title,
                description, finding.source(), finding.category());
    }

    private String normalizePath(String rawPath) {
        if (rawPath == null) {
            throw new IllegalArgumentException("Review pipeline contained an invalid finding path");
        }
        String path = rawPath.replace('\\', '/');
        if (path.isBlank() || path.length() > MAX_PATH_LENGTH || path.startsWith("/")
                || path.matches("^[A-Za-z]:.*") || path.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Review pipeline contained an invalid finding path");
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Review pipeline contained an invalid finding path");
            }
        }
        return path;
    }

    private String normalizeText(String value) {
        return value == null ? "" : WHITESPACE.matcher(value.trim()).replaceAll(" ");
    }

    private ReviewFinding merge(ReviewFinding first, ReviewFinding second) {
        Severity severity = severityPenalty(first.severity()) >= severityPenalty(second.severity())
                ? first.severity() : second.severity();
        Category category = categoryPriority(first.category()) >= categoryPriority(second.category())
                ? first.category() : second.category();
        ReviewFinding preferredText = compareNormalizedText(first, second) <= 0 ? first : second;
        Source source = first.source() == second.source() ? first.source() : Source.BOTH;
        return new ReviewFinding(first.filePath(), first.lineNumber(), severity, preferredText.title(),
                preferredText.description(), source, category);
    }

    private int compareNormalizedText(ReviewFinding first, ReviewFinding second) {
        int titleComparison = String.CASE_INSENSITIVE_ORDER.compare(first.title(), second.title());
        if (titleComparison == 0) {
            titleComparison = first.title().compareTo(second.title());
        }
        if (titleComparison != 0) {
            return titleComparison;
        }
        int descriptionComparison = String.CASE_INSENSITIVE_ORDER.compare(first.description(), second.description());
        return descriptionComparison == 0
                ? first.description().compareTo(second.description()) : descriptionComparison;
    }

    private int calculateScore(List<ReviewFinding> findings, Category category) {
        long penalty = findings.stream()
                .filter(finding -> category == null || finding.category() == category)
                .mapToLong(finding -> severityPenalty(finding.severity()))
                .sum();
        return (int) Math.max(0, 100 - Math.min(100, penalty));
    }

    private static int severityPenalty(Severity severity) {
        return switch (severity) {
            case CRITICAL -> 25;
            case HIGH -> 15;
            case MEDIUM -> 8;
            case LOW -> 3;
            case INFO -> 0;
        };
    }

    private static int categoryPriority(Category category) {
        return switch (category) {
            case SECURITY -> 3;
            case MAINTAINABILITY -> 2;
            case CODE_QUALITY -> 1;
        };
    }

    private String buildSummary(
            List<ChangedFile> changedFiles,
            List<ReviewFinding> findings,
            int overallScore,
            int qualityScore,
            int securityScore,
            int maintainabilityScore,
            MergeCounts counts) {
        long critical = count(findings, Severity.CRITICAL);
        long high = count(findings, Severity.HIGH);
        long medium = count(findings, Severity.MEDIUM);
        long low = count(findings, Severity.LOW);
        long info = count(findings, Severity.INFO);
        StringBuilder summary = new StringBuilder();
        if (findings.isEmpty()) {
            summary.append("No actionable findings were reported across ");
        } else {
            summary.append("Found ").append(findings.size()).append(" unique finding(s) across ");
        }
        summary.append(changedFiles.size()).append(" changed file(s). ")
                .append("Severity: critical ").append(critical)
                .append(", high ").append(high)
                .append(", medium ").append(medium)
                .append(", low ").append(low)
                .append(", info ").append(info).append(". ")
                .append("Scores (0-100): overall ").append(overallScore)
                .append(", code quality ").append(qualityScore)
                .append(", security ").append(securityScore)
                .append(", maintainability ").append(maintainabilityScore).append('.');
        if (findings.isEmpty()) {
            summary.append(" Automated analysis is not proof that the code is defect-free.");
        } else {
            ReviewFinding highestRisk = highestRisk(findings);
            summary.append(" Highest reported risk: [").append(highestRisk.severity()).append(" / ")
                    .append(highestRisk.category()).append("] ").append(highestRisk.filePath());
            if (highestRisk.lineNumber() != null) {
                summary.append(':').append(highestRisk.lineNumber());
            }
            summary.append(". Review its finding details for the suggested correction.");
        }
        if (counts.duplicates > 0) {
            summary.append(" Merged ").append(counts.duplicates).append(" duplicate report(s).");
        }
        if (counts.conflictingClassifications > 0) {
            summary.append(" Resolved ").append(counts.conflictingClassifications)
                    .append(" conflicting severity/category label(s) conservatively.");
        }
        appendCoverageNote(summary, changedFiles);
        return truncate(summary.toString(), MAX_PERSISTED_TEXT_LENGTH);
    }

    private long count(List<ReviewFinding> findings, Severity severity) {
        return findings.stream().filter(finding -> finding.severity() == severity).count();
    }

    private String buildRisks(List<ReviewFinding> findings, List<ChangedFile> changedFiles) {
        if (findings.isEmpty()) {
            StringBuilder risks = new StringBuilder(
                    "No actionable findings were reported; automated analysis is not proof that the code is defect-free.");
            appendCoverageNote(risks, changedFiles);
            return truncate(risks.toString(), MAX_PERSISTED_TEXT_LENGTH);
        }
        List<ReviewFinding> highestRisks = new ArrayList<>(findings);
        highestRisks.sort(RISK_ORDER);

        StringBuilder risks = new StringBuilder();
        int displayed = Math.min(highestRisks.size(), MAX_RISK_ENTRIES);
        for (int index = 0; index < displayed; index++) {
            ReviewFinding finding = highestRisks.get(index);
            if (!risks.isEmpty()) {
                risks.append('\n');
            }
            risks.append('[').append(finding.severity()).append(" / ").append(finding.category()).append("] ")
                    .append(finding.filePath());
            if (finding.lineNumber() != null) {
                risks.append(':').append(finding.lineNumber());
            }
            risks.append(" — ").append(finding.title()).append(": ").append(finding.description());
        }
        if (highestRisks.size() > displayed) {
            risks.append('\n').append("Additional findings omitted: ").append(highestRisks.size() - displayed).append('.');
        }
        appendCoverageNote(risks, changedFiles);
        return truncate(risks.toString(), MAX_PERSISTED_TEXT_LENGTH);
    }

    private void appendCoverageNote(StringBuilder text, List<ChangedFile> changedFiles) {
        long removedFiles = changedFiles.stream()
                .filter(file -> "removed".equalsIgnoreCase(file.status()))
                .count();
        long filesWithoutPatch = changedFiles.stream()
                .filter(file -> !"removed".equalsIgnoreCase(file.status()) && !file.hasPatch())
                .count();
        long filesWithoutSource = changedFiles.stream()
                .filter(file -> !"removed".equalsIgnoreCase(file.status())
                        && file.hasPatch() && !file.hasSourceContent())
                .count();
        if (removedFiles == 0 && filesWithoutPatch == 0 && filesWithoutSource == 0) {
            return;
        }

        text.append(" Analysis coverage is partial:");
        if (removedFiles > 0) {
            text.append(' ').append(removedFiles).append(" removed file(s) were not source-analyzed;");
        }
        if (filesWithoutPatch > 0) {
            text.append(' ').append(filesWithoutPatch).append(" file(s) had no patch for either analyzer;");
        }
        if (filesWithoutSource > 0) {
            text.append(" Semgrep source analysis was skipped for ").append(filesWithoutSource)
                    .append(" file(s) without retrievable source;");
        }
        text.setLength(text.length() - 1);
        text.append('.');
    }

    private ReviewFinding highestRisk(List<ReviewFinding> findings) {
        return findings.stream().min(RISK_ORDER).orElseThrow();
    }

    private String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength - 3) + "...";
    }

    private static final Comparator<ReviewFinding> FINDING_ORDER = Comparator
            .comparing(ReviewFinding::filePath)
            .thenComparing(ReviewFinding::lineNumber, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparingInt(finding -> -severityPenalty(finding.severity()))
            .thenComparing(ReviewFinding::title, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(ReviewFinding::description, String.CASE_INSENSITIVE_ORDER);

    private static final Comparator<ReviewFinding> RISK_ORDER = Comparator
            .comparingInt((ReviewFinding finding) -> -severityPenalty(finding.severity()))
            .thenComparingInt(finding -> -categoryPriority(finding.category()))
            .thenComparing(ReviewFinding::filePath)
            .thenComparing(ReviewFinding::lineNumber, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ReviewFinding::title, String.CASE_INSENSITIVE_ORDER);

    private record FindingKey(String path, Integer lineNumber, String title, String description) {
    }

    private static final class MergeCounts {
        private int duplicates;
        private int conflictingClassifications;
    }
}
