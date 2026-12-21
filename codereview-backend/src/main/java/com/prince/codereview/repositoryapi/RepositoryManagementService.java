package com.prince.codereview.repositoryapi;

import com.prince.codereview.api.PageResponse;
import com.prince.codereview.common.ApiException;
import com.prince.codereview.github.GitHubApiClient;
import com.prince.codereview.model.Repository;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.ReviewResultRepository;
import com.prince.codereview.repository.UserRepository;
import com.prince.codereview.review.GitHubPatEncryptionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

@Service
public class RepositoryManagementService {

    private final RepositoryRepository repositoryRepository;
    private final UserRepository userRepository;
    private final ReviewResultRepository reviewResultRepository;
    private final GitHubApiClient gitHubApiClient;
    private final GitHubPatEncryptionService patEncryptionService;
    private final String publicBaseUrl;
    private final SecureRandom secureRandom = new SecureRandom();
    private final TransactionTemplate registrationTransaction;

    public RepositoryManagementService(
            RepositoryRepository repositoryRepository,
            UserRepository userRepository,
            ReviewResultRepository reviewResultRepository,
            GitHubApiClient gitHubApiClient,
            GitHubPatEncryptionService patEncryptionService,
            @Value("${app.public-base-url:http://localhost:8080}") String publicBaseUrl,
            PlatformTransactionManager transactionManager) {
        this.repositoryRepository = repositoryRepository;
        this.userRepository = userRepository;
        this.reviewResultRepository = reviewResultRepository;
        this.gitHubApiClient = gitHubApiClient;
        this.patEncryptionService = patEncryptionService;
        this.publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
        this.registrationTransaction = new TransactionTemplate(transactionManager);
    }

    public RepositoryRegistrationResponse register(long userId, String requestedFullName) {
        String[] path = requestedFullName.trim().split("/", -1);
        if (path.length != 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_repository", "Repository must use owner/name format");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> notFound());
        if (user.getEncryptedPat() == null || user.getEncryptedPat().isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, "github_not_connected", "Connect a GitHub account first");
        }
        String token = patEncryptionService.decrypt(user.getEncryptedPat());
        GitHubApiClient.GitHubRepository verified = gitHubApiClient.repository(token, path[0], path[1]);
        if (!verified.fullName().equalsIgnoreCase(requestedFullName.trim())) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "github_invalid_response", "GitHub returned a different repository");
        }

        String encryptedPat = user.getEncryptedPat();
        return registrationTransaction.execute(status -> {
            User currentUser = userRepository.findByIdForUpdate(userId)
                    .orElseThrow(this::notFound);
            if (!Objects.equals(encryptedPat, currentUser.getEncryptedPat())
                    || !Objects.equals(user.getGithubUserId(), currentUser.getGithubUserId())) {
                throw new ApiException(HttpStatus.CONFLICT, "github_connection_changed",
                        "The GitHub connection changed while the repository was being verified");
            }
            Repository repository = new Repository();
            repository.setUser(currentUser);
            repository.setGithubRepoId(verified.id());
            repository.setFullName(verified.fullName());
            repository.setWebhookSecret(newWebhookSecret());
            repository.setActive(true);
            Repository saved = repositoryRepository.saveAndFlush(repository);
            return new RepositoryRegistrationResponse(saved.getId(), saved.getGithubRepoId(),
                    saved.getFullName(), saved.isActive(), saved.getCreatedAt(), saved.getWebhookSecret());
        });
    }

    @Transactional(readOnly = true)
    public PageResponse<RepositoryListItem> list(long userId, int page, int size, String sort) {
        var results = repositoryRepository.findByUserId(userId, pageRequest(page, size, sort));
        return PageResponse.from(results, repository -> new RepositoryListItem(repository.getId(),
                repository.getGithubRepoId(), repository.getFullName(), repository.isActive(), repository.getCreatedAt()));
    }

    @Transactional(readOnly = true)
    public RepositoryResponse details(long userId, long repositoryId) {
        return response(findOwned(userId, repositoryId), userId);
    }

    @Transactional
    public RepositoryResponse setActive(long userId, long repositoryId, boolean active) {
        Repository repository = findOwned(userId, repositoryId);
        repository.setActive(active);
        return response(repositoryRepository.save(repository), userId);
    }

    @Transactional(readOnly = true)
    public WebhookSetupResponse webhookSetup(long userId, long repositoryId) {
        Repository repository = findOwned(userId, repositoryId);
        return new WebhookSetupResponse(
                publicBaseUrl + "/api/webhooks/" + repository.getId(),
                java.util.List.of("pull_request"), java.util.List.of("opened", "synchronize"),
                repository.getWebhookSecret() != null && !repository.getWebhookSecret().isBlank());
    }

    @Transactional
    public String rotateWebhookSecret(long userId, long repositoryId) {
        Repository repository = findOwned(userId, repositoryId);
        String secret = newWebhookSecret();
        repository.setWebhookSecret(secret);
        repositoryRepository.save(repository);
        return secret;
    }

    private RepositoryResponse response(Repository repository, long userId) {
        return new RepositoryResponse(repository.getId(), repository.getGithubRepoId(), repository.getFullName(),
                repository.isActive(), repository.getCreatedAt(),
                repositoryRepository.countPullRequestsOwned(repository.getId(), userId),
                reviewResultRepository.countOwnedForRepository(userId, repository.getId()));
    }

    private Repository findOwned(long userId, long repositoryId) {
        return repositoryRepository.findByIdAndUserId(repositoryId, userId).orElseThrow(this::notFound);
    }

    private ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "The requested resource was not found");
    }

    private String newWebhookSecret() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private PageRequest pageRequest(int page, int size, String sort) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_pagination", "Page must be nonnegative and size must be 1 to 100");
        }
        Sort order = switch (sort == null ? "" : sort.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "createdat,desc" -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
            case "createdat,asc" -> Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_sort",
                    "Sort must be createdAt,desc or createdAt,asc");
        };
        return PageRequest.of(page, size, order);
    }
}
