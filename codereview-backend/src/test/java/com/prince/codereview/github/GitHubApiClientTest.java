package com.prince.codereview.github;

import com.prince.codereview.common.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GitHubApiClientTest {

    private MockRestServiceServer server;
    private GitHubApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GitHubApiClient(builder.build());
    }

    @Test
    void authenticatedUserUsesBearerPatAndReturnsGitHubIdentity() {
        server.expect(requestTo("https://api.github.test/user"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer synthetic-pat"))
                .andRespond(withSuccess("{\"id\":1234,\"login\":\"verified-user\"}",
                        org.springframework.http.MediaType.APPLICATION_JSON));

        assertThat(client.authenticatedUser("synthetic-pat"))
                .isEqualTo(new GitHubApiClient.GitHubUser(1234L, "verified-user"));
        server.verify();
    }

    @Test
    void repositoryIdentityAndReadPermissionComeFromGitHubResponse() {
        server.expect(requestTo("https://api.github.test/repos/acme/widget"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer synthetic-pat"))
                .andRespond(withSuccess("{\"id\":456,\"full_name\":\"acme/widget\",\"permissions\":{\"pull\":true}}",
                        org.springframework.http.MediaType.APPLICATION_JSON));

        assertThat(client.repository("synthetic-pat", "acme", "widget"))
                .isEqualTo(new GitHubApiClient.GitHubRepository(456L, "acme/widget"));
        server.verify();
    }

    @Test
    void invalidTokenAndDeniedRepositoryReturnSafeErrorsWithoutToken() {
        server.expect(requestTo("https://api.github.test/user"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo("https://api.github.test/repos/acme/private"))
                .andRespond(withSuccess("{\"id\":457,\"full_name\":\"acme/private\",\"permissions\":{\"pull\":false}}",
                        org.springframework.http.MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.authenticatedUser("synthetic-secret-token"))
                .isInstanceOf(ApiException.class)
                .hasMessage("GitHub did not accept the supplied token")
                .hasMessageNotContaining("synthetic-secret-token");

        assertThatThrownBy(() -> client.repository("synthetic-secret-token", "acme", "private"))
                .isInstanceOf(ApiException.class)
                .hasMessage("The connected GitHub account cannot read this repository");
        server.verify();
    }

    @Test
    void emptyTokenAndMalformedGitHubResponseAreRejected() {
        assertThatThrownBy(() -> client.authenticatedUser(" "))
                .isInstanceOf(ApiException.class).hasMessage("A GitHub personal access token is required");

        server.expect(requestTo("https://api.github.test/user"))
                .andRespond(withSuccess("{\"id\":0,\"login\":\"\"}",
                        org.springframework.http.MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.authenticatedUser("synthetic-pat"))
                .isInstanceOf(ApiException.class).hasMessage("GitHub returned an invalid account response");
        server.verify();
    }
}
