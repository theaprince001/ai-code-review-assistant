package com.prince.codereview.auth;

import com.prince.codereview.common.ApiException;
import com.prince.codereview.github.GitHubApiClient;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.UserRepository;
import com.prince.codereview.review.GitHubPatEncryptionService;
import com.prince.codereview.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Service
public class AuthService {

    private static final String INVALID_CREDENTIALS = "Email or password is incorrect";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final GitHubApiClient gitHubApiClient;
    private final GitHubPatEncryptionService patEncryptionService;
    private final TransactionTemplate claimTransaction;
    private final String dummyPasswordHash;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            GitHubApiClient gitHubApiClient,
            GitHubPatEncryptionService patEncryptionService,
            PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.gitHubApiClient = gitHubApiClient;
        this.patEncryptionService = patEncryptionService;
        this.claimTransaction = new TransactionTemplate(transactionManager);
        this.dummyPasswordHash = passwordEncoder.encode("no-account-password-timing-check");
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        validatePasswordBytes(request.password());
        String normalizedEmail = normalizeEmail(request.email());
        if (userRepository.existsByEmailNormalized(normalizedEmail)
                || !userRepository.findByEmailIgnoreCase(request.email().trim()).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "registration_conflict",
                    "An account cannot be created with the supplied information");
        }

        User user = new User();
        user.setEmail(request.email().trim());
        user.setEmailNormalized(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        try {
            User saved = userRepository.saveAndFlush(user);
            return response(saved);
        } catch (DataIntegrityViolationException exception) {
            // The unique normalized-email constraint resolves concurrent registrations.
            throw new ApiException(HttpStatus.CONFLICT, "registration_conflict",
                    "An account cannot be created with the supplied information");
        }
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        validatePasswordBytes(request.password());
        String normalizedEmail = normalizeEmail(request.email());
        User user = userRepository.findByEmailNormalized(normalizedEmail).orElse(null);
        String storedHash = user == null || user.getPasswordHash() == null
                ? dummyPasswordHash : user.getPasswordHash();
        boolean matches = passwordEncoder.matches(request.password(), storedHash);
        if (user == null || user.getPasswordHash() == null || !matches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", INVALID_CREDENTIALS);
        }
        return response(user);
    }

    public AuthResponse claimLegacyAccount(LegacyClaimRequest request) {
        validatePasswordBytes(request.password());
        GitHubApiClient.GitHubUser claimedIdentity = gitHubApiClient.authenticatedUser(request.githubPat());
        List<User> candidates = userRepository.findByEmailIgnoreCase(request.email().trim()).stream()
                .filter(this::isClaimable)
                .toList();
        if (candidates.size() != 1) {
            throw legacyClaimFailed();
        }

        User snapshot = candidates.getFirst();
        if (!provesLegacyIdentity(snapshot, claimedIdentity)) {
            throw legacyClaimFailed();
        }

        try {
            return claimTransaction.execute(status -> {
                User user = userRepository.findByIdForUpdate(snapshot.getId())
                        .orElseThrow(this::legacyClaimFailed);
                if (!isClaimable(user) || !sameLegacyState(snapshot, user)) {
                    throw legacyClaimFailed();
                }
                user.setEmailNormalized(normalizeEmail(request.email()));
                user.setPasswordHash(passwordEncoder.encode(request.password()));
                user.setGithubUserId(claimedIdentity.id());
                user.setGithubUsername(claimedIdentity.login());
                user.setEncryptedPat(patEncryptionService.encrypt(request.githubPat()));
                return response(userRepository.saveAndFlush(user));
            });
        } catch (DataIntegrityViolationException | ObjectOptimisticLockingFailureException exception) {
            throw legacyClaimFailed();
        }
    }

    @Transactional(readOnly = true)
    public UserProfileResponse profile(long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "invalid_token", "Authentication is required"));
        return profile(user);
    }

    private AuthResponse response(User user) {
        JwtService.IssuedToken issued = jwtService.issue(user.getId());
        return new AuthResponse(issued.value(), "Bearer", issued.expiresInSeconds(), profile(user));
    }

    private UserProfileResponse profile(User user) {
        return new UserProfileResponse(
                user.getId(), user.getEmail(), user.getCreatedAt(),
                user.getEncryptedPat() != null && !user.getEncryptedPat().isBlank(), user.getGithubUsername());
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isClaimable(User user) {
        return user.getPasswordHash() == null && user.getEmailNormalized() == null;
    }

    private boolean provesLegacyIdentity(User legacyUser, GitHubApiClient.GitHubUser claimedIdentity) {
        if (legacyUser.getGithubUserId() != null) {
            return legacyUser.getGithubUserId().equals(claimedIdentity.id());
        }
        if (legacyUser.getEncryptedPat() == null || legacyUser.getEncryptedPat().isBlank()) {
            return false;
        }

        try {
            String previousToken = patEncryptionService.decrypt(legacyUser.getEncryptedPat());
            GitHubApiClient.GitHubUser previousIdentity = gitHubApiClient.authenticatedUser(previousToken);
            return previousIdentity.id() == claimedIdentity.id();
        } catch (ApiException exception) {
            if (exception.status().is5xxServerError()) {
                throw exception;
            }
            return false;
        } catch (IllegalStateException exception) {
            return false;
        }
    }

    private boolean sameLegacyState(User snapshot, User current) {
        return Objects.equals(snapshot.getVersion(), current.getVersion())
                && Objects.equals(snapshot.getEmail(), current.getEmail())
                && Objects.equals(snapshot.getEmailNormalized(), current.getEmailNormalized())
                && Objects.equals(snapshot.getGithubUsername(), current.getGithubUsername())
                && Objects.equals(snapshot.getGithubUserId(), current.getGithubUserId())
                && Objects.equals(snapshot.getEncryptedPat(), current.getEncryptedPat());
    }

    private ApiException legacyClaimFailed() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "legacy_claim_failed", INVALID_CREDENTIALS);
    }

    private void validatePasswordBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_password", "Password is too long");
        }
    }
}
