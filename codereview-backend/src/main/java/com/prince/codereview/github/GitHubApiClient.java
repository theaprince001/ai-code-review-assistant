package com.prince.codereview.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.prince.codereview.common.ApiException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;

@Component
public class GitHubApiClient {

    private static final String API_VERSION = "2026-03-10";
    private final RestClient restClient;

    public GitHubApiClient(@Qualifier("githubRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    public GitHubUser authenticatedUser(String token) {
        JsonNode response = get(token, "/user");
        long id = positiveId(response.get("id"));
        String login = text(response.get("login"));
        if (id <= 0 || login == null) {
            throw new ApiException(502, "github_invalid_response", "GitHub returned an invalid account response");
        }
        return new GitHubUser(id, login);
    }

    public GitHubRepository repository(String token, String owner, String name) {
        JsonNode response = get(token, "/repos/{owner}/{repo}", owner, name);
        long id = positiveId(response.get("id"));
        String fullName = text(response.get("full_name"));
        JsonNode permissions = response.path("permissions");
        if (id <= 0 || fullName == null
                || (permissions.has("pull") && !permissions.path("pull").asBoolean())) {
            throw new ApiException(403, "github_repository_access_denied",
                    "The connected GitHub account cannot read this repository");
        }
        return new GitHubRepository(id, fullName);
    }

    private JsonNode get(String token, String path, Object... uriVariables) {
        if (token == null || token.isBlank()) {
            throw new ApiException(400, "github_token_required", "A GitHub personal access token is required");
        }
        try {
            JsonNode body = restClient.get()
                    .uri(path, uriVariables)
                    .headers(headers -> {
                        headers.setAccept(List.of(MediaType.parseMediaType("application/vnd.github+json")));
                        headers.setBearerAuth(token);
                        headers.set("X-GitHub-Api-Version", API_VERSION);
                    })
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null) {
                throw new ApiException(502, "github_invalid_response", "GitHub returned an empty response");
            }
            return body;
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status == 401) {
                throw new ApiException(400, "github_token_invalid", "GitHub did not accept the supplied token");
            }
            if (status == 403 || status == 404) {
                throw new ApiException(403, "github_access_denied",
                        "The connected GitHub account cannot access the requested resource");
            }
            if (status == 429 || status >= 500) {
                throw new ApiException(503, "github_unavailable", "GitHub is temporarily unavailable");
            }
            throw new ApiException(502, "github_request_failed", "GitHub could not complete the request");
        } catch (ResourceAccessException exception) {
            throw new ApiException(503, "github_unavailable", "GitHub is temporarily unavailable");
        }
    }

    private long positiveId(JsonNode node) {
        return node != null && node.isIntegralNumber() && node.canConvertToLong() && node.asLong() > 0
                ? node.asLong() : -1;
    }

    private String text(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }

    public record GitHubUser(long id, String login) {
    }

    public record GitHubRepository(long id, String fullName) {
    }
}
