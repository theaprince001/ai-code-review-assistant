package com.prince.codereview.review;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class GitHubFeedbackPublisher {

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 1000;
    private static final int MAX_BODY_LENGTH = 60_000;
    private static final MediaType GITHUB_JSON = MediaType.parseMediaType("application/vnd.github+json");
    private static final String API_VERSION = "2026-03-10";
    private static final Pattern SECRET_VALUE = Pattern.compile(
            "(?i)\\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,}|gsk_[A-Za-z0-9]{20,}|AKIA[0-9A-Z]{16})\\b");
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "(?s)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)([A-Za-z0-9_-]*(?:password|passwd|secret|token|api[_-]?key|private[_-]?key|credential|access[_-]?key)[A-Za-z0-9_-]*)([\"']?\\s*[:=]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s,;]+)");
    private static final Pattern AUTHORIZATION_CREDENTIAL = Pattern.compile(
            "(?i)(\\b(?:authorization|proxy-authorization)\\b[\"']?\\s*[:=]\\s*[\"']?(?:bearer|basic|token)\\s+)[A-Za-z0-9._~+/-]+=*");
    private static final Pattern JWT = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b");
    private static final Pattern URI_CREDENTIALS = Pattern.compile(
            "(?i)([a-z][a-z0-9+.-]*(?::[a-z][a-z0-9+.-]*)?://[^:/@\\s]+:)[^@/\\s]+(@)");

    private final RestClient restClient;
    private final GitHubPatEncryptionService patEncryptionService;

    public GitHubFeedbackPublisher(
            @Qualifier("githubRestClient") RestClient restClient,
            GitHubPatEncryptionService patEncryptionService) {
        this.restClient = restClient;
        this.patEncryptionService = patEncryptionService;
    }

    public GitHubFeedbackSession openSession(ReviewPublication review) {
        requireReviewedHeadSha(review);
        String token;
        try {
            token = patEncryptionService.decrypt(review.encryptedPat());
        } catch (IllegalStateException exception) {
            throw permanent(exception.getMessage());
        }

        try {
            JsonNode currentUser = getJson(token, "/user");
            JsonNode id = currentUser.path("id");
            JsonNode login = currentUser.path("login");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || review.githubUserId() == null
                    || id.asLong() != review.githubUserId() || !login.isTextual() || login.asText().isBlank()) {
                throw permanent("Stored GitHub PAT does not belong to the repository owner account");
            }
            RepositoryCoordinates repository = RepositoryCoordinates.parse(review.repositoryFullName());
            verifyCurrentRevision(token, repository, review);
            return new GitHubFeedbackSession(token, repository, review.pullRequestNumber(), login.asText());
        } catch (GitHubFeedbackException exception) {
            throw exception;
        } catch (RestClientResponseException exception) {
            throw mapHttpFailure(exception);
        } catch (ResourceAccessException exception) {
            throw retryable("GitHub authentication check timed out or failed", null);
        }
    }

    public Long publishSummary(GitHubFeedbackSession session, ReviewPublication review) {
        String marker = summaryMarker(review);
        if (review.githubIssueCommentId() != null) {
            return review.githubIssueCommentId();
        }
        Map<String, Long> existing = findOwnedComments(
                session, "/repos/{owner}/{repo}/issues/{number}/comments?per_page={perPage}&page={page}",
                Set.of(marker));
        Long existingId = existing.get(marker);
        if (existingId != null) {
            return existingId;
        }

        verifyCurrentRevision(session.token(), session.repository(), review);
        String body = summaryBody(review, marker);
        JsonNode created = postJson(session, "/repos/{owner}/{repo}/issues/{number}/comments",
                Map.of("body", body));
        Long commentId = positiveLong(created == null ? null : created.get("id"));
        if (commentId != null) {
            return commentId;
        }
        Long reconciled = findOwnedComments(
                session, "/repos/{owner}/{repo}/issues/{number}/comments?per_page={perPage}&page={page}",
                Set.of(marker)).get(marker);
        if (reconciled == null) {
            throw retryable("GitHub accepted a summary request but did not return a usable comment ID", null);
        }
        return reconciled;
    }

    public Map<Long, Long> publishInlineComments(GitHubFeedbackSession session, ReviewPublication review) {
        List<ReviewPublication.Finding> eligible = review.findings().stream()
                .filter(ReviewPublication.Finding::inlineEligible)
                .filter(finding -> finding.lineNumber() != null && finding.lineNumber() > 0)
                .sorted(Comparator.comparing(ReviewPublication.Finding::filePath)
                        .thenComparing(ReviewPublication.Finding::lineNumber)
                        .thenComparing(ReviewPublication.Finding::id))
                .toList();
        if (eligible.isEmpty()) {
            return Map.of();
        }

        Map<Long, Long> foundIds = new HashMap<>();
        Set<String> markers = new HashSet<>();
        for (ReviewPublication.Finding finding : eligible) {
            if (finding.githubReviewCommentId() != null) {
                foundIds.put(finding.id(), finding.githubReviewCommentId());
            } else {
                markers.add(findingMarker(review, finding));
            }
        }
        if (markers.isEmpty()) {
            return Map.copyOf(foundIds);
        }

        Map<String, Long> existing = findOwnedComments(
                session, "/repos/{owner}/{repo}/pulls/{number}/comments?per_page={perPage}&page={page}", markers);
        for (ReviewPublication.Finding finding : eligible) {
            Long commentId = existing.get(findingMarker(review, finding));
            if (commentId != null) {
                foundIds.put(finding.id(), commentId);
            }
        }

        List<ReviewPublication.Finding> missing = eligible.stream()
                .filter(finding -> !foundIds.containsKey(finding.id()))
                .toList();
        if (missing.isEmpty()) {
            return Map.copyOf(foundIds);
        }

        verifyCurrentRevision(session.token(), session.repository(), review);
        List<Map<String, Object>> comments = new ArrayList<>(missing.size());
        for (ReviewPublication.Finding finding : missing) {
            comments.add(Map.of(
                    "path", finding.filePath(),
                    "line", finding.lineNumber(),
                    "side", "RIGHT",
                    "body", inlineBody(finding, findingMarker(review, finding))));
        }
        Map<String, Object> request = Map.of(
                "commit_id", review.reviewedHeadSha(),
                "event", "COMMENT",
                "body", "Automated findings for the reviewed pull request revision.",
                "comments", comments);
        postJson(session, "/repos/{owner}/{repo}/pulls/{number}/reviews", request);

        Map<String, Long> reconciled = findOwnedComments(
                session, "/repos/{owner}/{repo}/pulls/{number}/comments?per_page={perPage}&page={page}", markers);
        for (ReviewPublication.Finding finding : missing) {
            Long commentId = reconciled.get(findingMarker(review, finding));
            if (commentId == null) {
                throw retryable("GitHub accepted inline review comments but reconciliation did not find all IDs", null);
            }
            foundIds.put(finding.id(), commentId);
        }
        return Map.copyOf(foundIds);
    }

    public void verifyCurrentRevision(GitHubFeedbackSession session, ReviewPublication review) {
        verifyCurrentRevision(session.token(), session.repository(), review);
    }

    private void verifyCurrentRevision(String token, RepositoryCoordinates repository, ReviewPublication review) {
        requireReviewedHeadSha(review);
        JsonNode pullRequest = getJson(token, "/repos/{owner}/{repo}/pulls/{number}",
                repository.owner(), repository.name(), review.pullRequestNumber());
        JsonNode number = pullRequest.get("number");
        JsonNode state = pullRequest.path("state");
        JsonNode repositoryName = pullRequest.path("base").path("repo").path("full_name");
        JsonNode headSha = pullRequest.path("head").path("sha");
        if (number == null || !number.isIntegralNumber() || number.asInt() != review.pullRequestNumber()
                || !repositoryName.isTextual()
                || !repositoryName.asText().equalsIgnoreCase(review.repositoryFullName())) {
            throw permanent("GitHub returned a pull request for a different repository or number");
        }
        if (!state.isTextual() || !"open".equalsIgnoreCase(state.asText())) {
            throw permanent("Pull request is missing or closed; feedback was not published");
        }
        if (!headSha.isTextual() || !review.reviewedHeadSha().equals(headSha.asText())) {
            throw new GitHubFeedbackException(
                    "Pull request head changed after review; feedback was marked superseded",
                    false, true, null);
        }
    }

    private void requireReviewedHeadSha(ReviewPublication review) {
        if (review == null || review.reviewedHeadSha() == null || review.reviewedHeadSha().isBlank()) {
            throw permanent("Stored reviewed commit SHA is missing; feedback was not published");
        }
    }

    private String summaryBody(ReviewPublication review, String marker) {
        StringBuilder body = new StringBuilder();
        body.append("## Automated code review\n\n")
                .append(markdown(review.summaryText() == null ? "Review completed." : review.summaryText()))
                .append("\n\nReviewed commit: `").append(markdown(review.reviewedHeadSha())).append('`')
                .append("\n\n## Heuristic scores\n\n")
                .append("These are backend-calculated heuristics, not objective measures of code quality.\n\n")
                .append("- Overall: **").append(review.overallScore()).append("/100**\n")
                .append("- Code quality: **").append(review.qualityScore()).append("/100**\n")
                .append("- Security: **").append(review.securityScore()).append("/100**\n")
                .append("- Maintainability: **").append(review.maintainabilityScore()).append("/100**\n\n")
                .append("## Findings\n\n");
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String severity : List.of("CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO")) {
            counts.put(severity, 0);
        }
        review.findings().forEach(finding -> counts.computeIfPresent(
                finding.severity(), (ignored, count) -> count + 1));
        body.append("Total: **").append(review.findings().size()).append("** — ");
        body.append(counts.entrySet().stream().map(entry -> entry.getKey() + " " + entry.getValue())
                .collect(java.util.stream.Collectors.joining(", "))).append(".\n\n");

        if (review.findings().isEmpty()) {
            body.append("Semgrep and Groq reported no findings. This does not guarantee that the code is free of defects or security issues.\n\n");
        } else {
            appendImportantFindings(body, review);
        }
        body.append("## Review coverage\n\n")
                .append("Sources: Semgrep static analysis and Groq AI; `BOTH` means both reported the finding.\n\n")
                .append("Changed files analyzed: ").append(review.changedFileCount() == null ? "unknown" : review.changedFileCount())
                .append(". Inline comments are limited to valid new-side lines present in the reviewed diff; other findings remain in this summary.\n\n")
                .append("GitHub file listings are capped at 3,000 files, and source files over 1 MiB are skipped by source retrieval. These limits can reduce review coverage.\n\n")
                .append("Groq receives available patches in one request without diff chunking; very large pull requests can exceed provider context limits.\n\n");
        String safeBody = limitBody(body.toString());
        return safeBody + "\n\n" + marker;
    }

    private void appendImportantFindings(StringBuilder body, ReviewPublication review) {
        List<ReviewPublication.Finding> ordered = review.findings().stream()
                .sorted(Comparator.comparingInt((ReviewPublication.Finding finding) -> severityRank(finding.severity()))
                        .thenComparing(ReviewPublication.Finding::filePath)
                        .thenComparing(ReviewPublication.Finding::lineNumber, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ReviewPublication.Finding::title, Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER)))
                .toList();
        Set<Long> shown = new HashSet<>();
        body.append("Important findings:\n\n");
        for (ReviewPublication.Finding finding : ordered.stream().limit(10).toList()) {
            appendFinding(body, finding);
            shown.add(finding.id());
        }
        List<ReviewPublication.Finding> summaryOnly = ordered.stream()
                .filter(finding -> !finding.inlineEligible() && !shown.contains(finding.id()))
                .toList();
        if (!summaryOnly.isEmpty()) {
            body.append("\nAdditional findings without a valid inline diff location:\n\n");
            for (ReviewPublication.Finding finding : summaryOnly) {
                appendFinding(body, finding);
            }
        }
    }

    private void appendFinding(StringBuilder body, ReviewPublication.Finding finding) {
        body.append("- **").append(markdown(finding.severity())).append(" — ")
                .append(markdown(finding.title() == null ? "Finding" : finding.title())).append("** at `")
                .append(markdown(finding.filePath())).append('`');
        if (finding.lineNumber() != null) {
            body.append(':').append(finding.lineNumber());
        }
        body.append(" (source: ").append(markdown(sourceLabel(finding.source()))).append("): ")
                .append(markdown(finding.message())).append('\n');
    }

    private String inlineBody(ReviewPublication.Finding finding, String marker) {
        return "**" + markdown(finding.severity()) + " — "
                + markdown(finding.title() == null ? "Finding" : finding.title()) + "**\n\n"
                + markdown(finding.message()) + "\n\nSource: " + markdown(sourceLabel(finding.source()))
                + "\n\n" + marker;
    }

    private String markdown(String text) {
        String value = text == null ? "" : text;
        value = PRIVATE_KEY.matcher(value).replaceAll("[REDACTED PRIVATE KEY]");
        value = SECRET_VALUE.matcher(value).replaceAll("[REDACTED CREDENTIAL]");
        value = SECRET_ASSIGNMENT.matcher(value).replaceAll("$1$2[REDACTED]");
        value = AUTHORIZATION_CREDENTIAL.matcher(value).replaceAll("$1[REDACTED CREDENTIAL]");
        value = JWT.matcher(value).replaceAll("[REDACTED JWT]");
        value = URI_CREDENTIALS.matcher(value).replaceAll("$1[REDACTED]$2");
        value = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        StringBuilder escaped = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if ("\\`*_{}[]()#+-.!|~".indexOf(character) >= 0) {
                escaped.append('\\');
            }
            if (character == '\r' || character == '\0') {
                continue;
            }
            escaped.append(character);
        }
        return escaped.toString();
    }

    private String limitBody(String body) {
        return body.length() <= MAX_BODY_LENGTH
                ? body : body.substring(0, MAX_BODY_LENGTH - 48) + "\n\n[Summary truncated to GitHub comment limits.]";
    }

    private int severityRank(String severity) {
        return switch (severity == null ? "" : severity.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            default -> 4;
        };
    }

    private String sourceLabel(String source) {
        return switch (source == null ? "" : source) {
            case "STATIC_ANALYSIS" -> "Semgrep";
            case "AI" -> "Groq AI";
            case "BOTH" -> "Semgrep and Groq AI";
            default -> "Unknown source";
        };
    }

    private String summaryMarker(ReviewPublication review) {
        return "<!-- ai-code-review-assistant:result:" + review.resultId() + ":sha:" + review.reviewedHeadSha() + " -->";
    }

    private String findingMarker(ReviewPublication review, ReviewPublication.Finding finding) {
        return "<!-- ai-code-review-assistant:result:" + review.resultId() + ":finding:" + finding.id()
                + ":sha:" + review.reviewedHeadSha() + " -->";
    }

    private Map<String, Long> findOwnedComments(
            GitHubFeedbackSession session,
            String endpoint,
            Set<String> expectedMarkers) {
        Map<String, Long> found = new HashMap<>();
        if (expectedMarkers.isEmpty()) {
            return found;
        }
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode response = getJson(session.token(), endpoint,
                    session.repository().owner(), session.repository().name(), session.pullRequestNumber(),
                    PAGE_SIZE, page);
            if (!response.isArray()) {
                throw retryable("GitHub returned an invalid comment-list response", null);
            }
            for (JsonNode comment : response) {
                JsonNode body = comment.path("body");
                JsonNode login = comment.path("user").path("login");
                Long id = positiveLong(comment.get("id"));
                if (id == null || !body.isTextual() || !login.isTextual()
                        || !login.asText().equalsIgnoreCase(session.githubUsername())) {
                    continue;
                }
                for (String marker : expectedMarkers) {
                    if (body.asText().contains(marker)) {
                        found.putIfAbsent(marker, id);
                    }
                }
            }
            if (found.size() == expectedMarkers.size() || response.size() < PAGE_SIZE) {
                return found;
            }
        }
        throw retryable("GitHub comment pagination exceeded its safety limit", null);
    }

    private JsonNode getJson(String token, String path, Object... uriVariables) {
        try {
            JsonNode response = restClient.get()
                    .uri(path, uriVariables)
                    .headers(headers -> addHeaders(headers, token))
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                throw retryable("GitHub returned an empty API response", null);
            }
            return response;
        } catch (RestClientResponseException exception) {
            throw mapHttpFailure(exception);
        } catch (ResourceAccessException exception) {
            throw retryable("GitHub API request timed out or failed", null);
        }
    }

    private JsonNode postJson(GitHubFeedbackSession session, String path, Object body) {
        try {
            return restClient.post()
                    .uri(path, session.repository().owner(), session.repository().name(), session.pullRequestNumber())
                    .headers(headers -> addHeaders(headers, session.token()))
                    .contentType(GITHUB_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException exception) {
            throw mapHttpFailure(exception);
        } catch (ResourceAccessException exception) {
            throw retryable("GitHub publication request timed out or failed; the next attempt will reconcile first", null);
        }
    }

    private void addHeaders(HttpHeaders headers, String token) {
        headers.setAccept(List.of(GITHUB_JSON));
        headers.setBearerAuth(token);
        headers.set("X-GitHub-Api-Version", API_VERSION);
    }

    private GitHubFeedbackException mapHttpFailure(RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        HttpHeaders headers = exception.getResponseHeaders();
        if (status >= 500 || status == 429 || isRateLimited(status, headers, exception.getResponseBodyAsString())) {
            Duration delay = retryAfter(headers);
            if (delay == null && (status == 429 || status == 403)) {
                delay = Duration.ofMinutes(1);
            }
            return retryable("GitHub API returned HTTP " + status, delay);
        }
        return permanent("GitHub API returned HTTP " + status);
    }

    private boolean isRateLimited(int status, HttpHeaders headers, String responseBody) {
        if (status != 403) {
            return false;
        }
        if (headers != null && (headers.containsKey("Retry-After")
                || "0".equals(headers.getFirst("X-RateLimit-Remaining")))) {
            return true;
        }
        String lowerBody = responseBody == null ? "" : responseBody.toLowerCase(Locale.ROOT);
        return lowerBody.contains("rate limit exceeded") || lowerBody.contains("secondary rate limit");
    }

    private Duration retryAfter(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String retryAfter = headers.getFirst("Retry-After");
        if (retryAfter != null) {
            try {
                return Duration.ofSeconds(Math.max(1, Long.parseLong(retryAfter.trim())));
            } catch (NumberFormatException ignored) {
                try {
                    return Duration.between(Instant.now(), ZonedDateTime.parse(
                            retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).isNegative()
                            ? Duration.ofSeconds(1)
                            : Duration.between(Instant.now(), ZonedDateTime.parse(
                                    retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                } catch (RuntimeException invalidDate) {
                    return null;
                }
            }
        }
        String reset = headers.getFirst("X-RateLimit-Reset");
        if (reset != null) {
            try {
                return Duration.between(Instant.now(), Instant.ofEpochSecond(Long.parseLong(reset)))
                        .isNegative() ? Duration.ofSeconds(1)
                        : Duration.between(Instant.now(), Instant.ofEpochSecond(Long.parseLong(reset)));
            } catch (RuntimeException invalidReset) {
                return null;
            }
        }
        return null;
    }

    private Long positiveLong(JsonNode node) {
        return node != null && node.isIntegralNumber() && node.canConvertToLong() && node.asLong() > 0
                ? node.asLong() : null;
    }

    private GitHubFeedbackException retryable(String message, Duration retryAfter) {
        return new GitHubFeedbackException(message, true, false, retryAfter);
    }

    private GitHubFeedbackException permanent(String message) {
        return new GitHubFeedbackException(message, false, false, null);
    }

    static record RepositoryCoordinates(String owner, String name) {
        static RepositoryCoordinates parse(String fullName) {
            if (fullName == null) {
                throw new GitHubFeedbackException("Repository identity is missing", false, false, null);
            }
            String[] parts = fullName.split("/", -1);
            if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9-]+")
                    || !parts[1].matches("[A-Za-z0-9._-]+")) {
                throw new GitHubFeedbackException("Repository identity is invalid", false, false, null);
            }
            return new RepositoryCoordinates(parts[0], parts[1]);
        }
    }
}
