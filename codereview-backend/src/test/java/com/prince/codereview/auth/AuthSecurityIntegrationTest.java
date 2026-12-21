package com.prince.codereview.auth;

import com.prince.codereview.repository.UserRepository;
import com.prince.codereview.common.ApiException;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthSecurityIntegrationTest {

    private static final String TEST_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AuthService authService;

    @Test
    void registrationHashesPasswordAndIssuedJwtAuthenticatesProfile() throws Exception {
        String email = uniqueEmail();
        String password = "strong-password-123";
        String response = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").isNumber())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.githubConnected").value(false))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.user.encryptedPat").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String token = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response)
                .path("accessToken").asText();

        var user = userRepository.findByEmailNormalized(email).orElseThrow();
        assertThat(user.getPasswordHash()).isNotEqualTo(password).startsWith("$2a$");
        assertThat(user.getGithubUsername()).isNull();
        assertThat(user.getEncryptedPat()).isNull();
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId()))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.encryptedPat").doesNotExist());
        mockMvc.perform(get("/api/dashboard/overview").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connectedRepositories").value(0))
                .andExpect(jsonPath("$.scoreTrend").isArray());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email.toUpperCase() + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void duplicateEmailIsRaceSafeAndInvalidRegistrationIsRejected() throws Exception {
        String email = uniqueEmail();
        String registration = "{\"email\":\"" + email + "\",\"password\":\"strong-password-123\"}";
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email.toUpperCase() + "\",\"password\":\"strong-password-123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("registration_conflict"));
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
        String oversizedEmail = "a".repeat(250) + "@x.test";
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + oversizedEmail + "\",\"password\":\"strong-password-123\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void concurrentRegistrationsForSameNormalizedEmailCreateOnlyOneAccount() throws Exception {
        String email = uniqueEmail();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(() -> registerAfter(start, email));
            Future<Boolean> second = executor.submit(() -> registerAfter(start, email.toUpperCase()));
            start.countDown();

            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(userRepository.findByEmailNormalized(email).orElseThrow()).isNotNull();
            assertThat(userRepository.findByEmailIgnoreCase(email)).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void bcryptPasswordsOver72Utf8BytesCannotBeRegisteredOrUsedToBypassLogin() throws Exception {
        String email = uniqueEmail();
        String password = "😀".repeat(18); // 72 UTF-8 bytes but fewer than 72 Java characters.
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "x\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void loginFailureDoesNotRevealWhetherAnAccountExists() throws Exception {
        String unknown = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"missing@example.test\",\"password\":\"strong-password-123\"}"))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String wrongPassword = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + createAccount() + "\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        assertThat(wrongPassword).isEqualTo(unknown);
        assertThat(unknown).doesNotContain("strong-password-123").doesNotContain("missing@example.test");
    }

    @Test
    void missingMalformedExpiredAndWrongSignatureTokensAreRejected() throws Exception {
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer malformed"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token(TEST_KEY, Instant.now().minusSeconds(60))))
                .andExpect(status().isUnauthorized());
        String otherKey = Base64.getEncoder().encodeToString("another-signing-key-for-test-only".getBytes());
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token(otherKey, Instant.now().plusSeconds(60))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void reviewAndDashboardEndpointsRequireJwt() throws Exception {
        mockMvc.perform(get("/api/dashboard/overview")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/reviews")).andExpect(status().isUnauthorized());
    }

    private String createAccount() throws Exception {
        String email = uniqueEmail();
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"strong-password-123\"}"))
                .andExpect(status().isCreated());
        return email;
    }

    private boolean registerAfter(CountDownLatch start, String email) throws InterruptedException {
        start.await();
        try {
            authService.register(new RegisterRequest(email, "strong-password-123"));
            return true;
        } catch (ApiException exception) {
            return false;
        }
    }

    private String uniqueEmail() {
        return "sprint5-" + UUID.randomUUID() + "@example.test";
    }

    private String token(String encodedSecret, Instant expiresAt) {
        SecretKey key = new SecretKeySpec(Base64.getDecoder().decode(encodedSecret), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject("1").issuedAt(now.minusSeconds(120))
                .expiresAt(expiresAt).claim("token_use", "access").build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
