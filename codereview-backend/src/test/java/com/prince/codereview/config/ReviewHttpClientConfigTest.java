package com.prince.codereview.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReviewHttpClientConfigTest {

    @Test
    void getRequestsDoNotFollowRedirects() throws Exception {
        InspectableFactory factory = new InspectableFactory();
        RecordingConnection connection = new RecordingConnection();

        factory.prepareGet(connection);

        assertThat(connection.followsRedirects).isFalse();
    }

    @Test
    void githubApiBaseRequiresHttpsExceptForLoopbackDevelopmentServers() {
        ReviewHttpClientConfig config = new ReviewHttpClientConfig();

        assertThat(config.githubRestClient("https://api.github.com/", 30)).isNotNull();
        assertThat(config.githubRestClient("http://localhost:8081/api/v3", 30)).isNotNull();
        assertThat(config.githubRestClient("http://127.0.0.1:8081/api/v3", 30)).isNotNull();
    }

    @Test
    void githubApiBaseRejectsRemoteHttpAndEmbeddedCredentialsWithoutEchoingInput() {
        ReviewHttpClientConfig config = new ReviewHttpClientConfig();

        assertThatThrownBy(() -> config.githubRestClient("http://github.example/api/v3", 30))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must use HTTPS")
                .hasMessageNotContaining("github.example");
        assertThatThrownBy(() -> config.githubRestClient("https://user:secret@github.example/api/v3", 30))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("secret");
        assertThatThrownBy(() -> config.githubRestClient("https://github.example/api/v3?token=secret", 30))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("secret");
    }

    private static final class InspectableFactory extends ReviewHttpClientConfig.NoRedirectRequestFactory {
        void prepareGet(HttpURLConnection connection) throws IOException {
            super.prepareConnection(connection, "GET");
        }
    }

    private static final class RecordingConnection extends HttpURLConnection {
        private boolean followsRedirects;

        private RecordingConnection() throws IOException {
            super(new URL("https://api.github.com/user"));
        }

        @Override
        public void setInstanceFollowRedirects(boolean followRedirects) {
            this.followsRedirects = followRedirects;
        }

        @Override
        public void connect() {
        }

        @Override
        public void disconnect() {
        }

        @Override
        public boolean usingProxy() {
            return false;
        }
    }
}
