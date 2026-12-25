package com.prince.codereview.review;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Service
public class GitHubDiffService {

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 30;
    private static final int MAX_SOURCE_BYTES = 1_048_576;
    private static final MediaType GITHUB_JSON = MediaType.parseMediaType("application/vnd.github+json");
    private static final MediaType GITHUB_RAW = MediaType.parseMediaType("application/vnd.github.raw+json");

    private final RestClient restClient;

    public GitHubDiffService(@Qualifier("githubRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    public List<ChangedFile> extractDiff(String repositoryFullName, int pullRequestNumber, String token) {
        return extractPullRequestDiff(repositoryFullName, pullRequestNumber, token).changedFiles();
    }

    public PullRequestDiff extractPullRequestDiff(String repositoryFullName, int pullRequestNumber, String token) {
        if (pullRequestNumber <= 0) {
            throw new IllegalArgumentException("Pull request number must be positive");
        }
        if (token == null || token.isBlank()) {
            throw new ReviewIntegrationException("A connected GitHub account is required to review this repository");
        }
        RepositoryCoordinates repository = RepositoryCoordinates.parse(repositoryFullName);
        String headSha = getHeadSha(repository, pullRequestNumber, token);
        List<FileChange> fileChanges = loadFileChanges(repository, pullRequestNumber, token);
        List<ChangedFile> changedFiles = new ArrayList<>(fileChanges.size());
        for (FileChange file : fileChanges) {
            String source = "removed".equals(file.status()) ? null : loadSource(repository, file.path(), headSha, token);
            changedFiles.add(new ChangedFile(
                    file.path(), file.status(), file.additions(), file.deletions(), file.patch(), source));
        }
        if (!headSha.equals(getHeadSha(repository, pullRequestNumber, token))) {
            throw new ReviewIntegrationException("GitHub pull request changed while its diff was being extracted");
        }
        return new PullRequestDiff(headSha, changedFiles);
    }

    private String getHeadSha(RepositoryCoordinates repository, int pullRequestNumber, String token) {
        JsonNode pullRequest = getJson(
                token,
                "/repos/{owner}/{repo}/pulls/{number}",
                repository.owner(), repository.name(), pullRequestNumber);
        JsonNode headShaNode = pullRequest.path("head").path("sha");
        if (!headShaNode.isTextual() || headShaNode.asText().isBlank()) {
            throw new ReviewIntegrationException("GitHub pull request response did not include a head SHA");
        }
        return headShaNode.asText();
    }

    private List<FileChange> loadFileChanges(RepositoryCoordinates repository, int pullRequestNumber, String token) {
        List<FileChange> files = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode response = getJson(
                    token,
                    "/repos/{owner}/{repo}/pulls/{number}/files?per_page={perPage}&page={page}",
                    repository.owner(), repository.name(), pullRequestNumber, PAGE_SIZE, page);
            if (!response.isArray()) {
                throw new ReviewIntegrationException("GitHub returned an invalid pull request files response");
            }
            if (response.isEmpty()) {
                break;
            }

            for (JsonNode file : response) {
                files.add(parseFileChange(file));
            }
            if (response.size() < PAGE_SIZE) {
                break;
            }
        }
        return files;
    }

    private FileChange parseFileChange(JsonNode file) {
        if (!file.isObject()) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file entry");
        }
        JsonNode pathNode = file.path("filename");
        JsonNode statusNode = file.path("status");
        JsonNode additions = file.get("additions");
        JsonNode deletions = file.get("deletions");
        JsonNode patchNode = file.get("patch");
        if (!pathNode.isTextual() || !statusNode.isTextual()
                || additions == null || !additions.isIntegralNumber() || !additions.canConvertToInt()
                || deletions == null || !deletions.isIntegralNumber() || !deletions.canConvertToInt()
                || additions.asInt() < 0 || deletions.asInt() < 0
                || (patchNode != null && !patchNode.isNull() && !patchNode.isTextual())) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file entry");
        }
        String path = pathNode.asText();
        String status = statusNode.asText();
        if (path.isBlank() || status.isBlank()) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file entry");
        }
        validateFilePath(path);
        String patch = patchNode != null && !patchNode.isNull() ? patchNode.asText() : null;
        if (!"removed".equalsIgnoreCase(status)
                && !DiffLineNumbers.matchesChangeCounts(patch, additions.asInt(), deletions.asInt())) {
            throw new ReviewIntegrationException("GitHub returned an incomplete changed-file patch");
        }
        return new FileChange(path, status, additions.asInt(), deletions.asInt(), patch);
    }

    private String loadSource(RepositoryCoordinates repository, String path, String headSha, String token) {
        try {
            return restClient.get()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/repos/{owner}/{repo}/contents");
                        builder.pathSegment(path.split("/", -1));
                        return builder.queryParam("ref", headSha)
                                .build(repository.owner(), repository.name());
                    })
                    .headers(headers -> {
                        headers.setAccept(List.of(GITHUB_RAW));
                        addAuthorization(headers, token);
                    })
                    .exchange((request, response) -> readSource(response));
        } catch (RestClientResponseException exception) {
            throw githubHttpFailure(exception);
        } catch (ResourceAccessException exception) {
            throw new ReviewIntegrationException("GitHub source request failed because of a network error or timeout", exception);
        } catch (ReviewIntegrationException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ReviewIntegrationException("GitHub returned an unreadable source file", exception);
        }
    }

    private String readSource(ClientHttpResponse response) throws IOException {
        try (response) {
            HttpStatusCode status = response.getStatusCode();
            if (!status.is2xxSuccessful()) {
                throw new ReviewIntegrationException("GitHub source request failed with HTTP " + status.value());
            }
            if (response.getHeaders().getContentLength() > MAX_SOURCE_BYTES) {
                return null;
            }
            byte[] bytes = response.getBody().readNBytes(MAX_SOURCE_BYTES + 1);
            if (bytes.length > MAX_SOURCE_BYTES) {
                return null;
            }
            for (byte value : bytes) {
                if (value == 0) {
                    return null;
                }
            }
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
            } catch (CharacterCodingException exception) {
                return null;
            }
        }
    }

    private JsonNode getJson(String token, String path, Object... uriVariables) {
        try {
            JsonNode response = restClient.get()
                    .uri(path, uriVariables)
                    .headers(headers -> {
                        headers.setAccept(List.of(GITHUB_JSON));
                        addAuthorization(headers, token);
                    })
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                throw new ReviewIntegrationException("GitHub returned an empty response");
            }
            return response;
        } catch (RestClientResponseException exception) {
            throw githubHttpFailure(exception);
        } catch (ResourceAccessException exception) {
            throw new ReviewIntegrationException("GitHub API request failed because of a network error or timeout", exception);
        } catch (ReviewIntegrationException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ReviewIntegrationException("GitHub returned an unreadable API response", exception);
        }
    }

    private ReviewIntegrationException githubHttpFailure(RestClientResponseException exception) {
        return new ReviewIntegrationException(
                "GitHub API request failed with HTTP " + exception.getStatusCode().value(), exception);
    }

    private void addAuthorization(HttpHeaders headers, String token) {
        headers.setBearerAuth(token);
    }

    private void validateFilePath(String path) {
        if (path.startsWith("/") || path.contains("\\") || path.indexOf('\0') >= 0) {
            throw new ReviewIntegrationException("GitHub returned an invalid changed file path");
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) {
                throw new ReviewIntegrationException("GitHub returned an invalid changed file path");
            }
        }
    }

    private record FileChange(String path, String status, int additions, int deletions, String patch) {
    }

    private record RepositoryCoordinates(String owner, String name) {
        private static RepositoryCoordinates parse(String fullName) {
            if (fullName == null) {
                throw new IllegalArgumentException("Repository full name is required");
            }
            String[] parts = fullName.split("/", -1);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()
                    || parts[0].contains(" ") || parts[1].contains(" ")) {
                throw new IllegalArgumentException("Repository full name must use owner/repository format");
            }
            return new RepositoryCoordinates(parts[0], parts[1]);
        }
    }
}
