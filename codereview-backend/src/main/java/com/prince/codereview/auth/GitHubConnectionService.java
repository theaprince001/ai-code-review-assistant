package com.prince.codereview.auth;

import com.prince.codereview.common.ApiException;
import com.prince.codereview.github.GitHubApiClient;
import com.prince.codereview.model.User;
import com.prince.codereview.repository.RepositoryRepository;
import com.prince.codereview.repository.UserRepository;
import com.prince.codereview.review.GitHubPatEncryptionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GitHubConnectionService {

    private final UserRepository userRepository;
    private final RepositoryRepository repositoryRepository;
    private final GitHubApiClient gitHubApiClient;
    private final GitHubPatEncryptionService patEncryptionService;
    private final TransactionTemplate connectionTransaction;

    public GitHubConnectionService(
            UserRepository userRepository,
            RepositoryRepository repositoryRepository,
            GitHubApiClient gitHubApiClient,
            GitHubPatEncryptionService patEncryptionService,
            PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.repositoryRepository = repositoryRepository;
        this.gitHubApiClient = gitHubApiClient;
        this.patEncryptionService = patEncryptionService;
        this.connectionTransaction = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public GitHubConnectionResponse status(long userId) {
        return response(findUser(userId));
    }

    public GitHubConnectionResponse connect(long userId, String token) {
        GitHubApiClient.GitHubUser githubUser = gitHubApiClient.authenticatedUser(token);
        try {
            return connectionTransaction.execute(status -> {
                User user = findUserForUpdate(userId);
                if (user.getGithubUserId() == null && user.getGithubUsername() != null) {
                    throw new ApiException(HttpStatus.CONFLICT, "github_account_mismatch",
                            "The existing GitHub identity must be verified before connecting a token");
                }
                if (user.getGithubUserId() != null && !user.getGithubUserId().equals(githubUser.id())) {
                    throw new ApiException(HttpStatus.CONFLICT, "github_account_mismatch",
                            "The supplied token belongs to a different GitHub account");
                }
                if (user.getGithubUserId() == null && repositoryRepository.existsByUserId(userId)) {
                    throw new ApiException(HttpStatus.CONFLICT, "github_account_mismatch",
                            "The connected repositories are bound to another GitHub account");
                }
                if (userRepository.existsByGithubUserIdAndIdNot(githubUser.id(), userId)) {
                    throw new ApiException(HttpStatus.CONFLICT, "github_account_mismatch",
                            "This GitHub account is already connected to another application account");
                }

                user.setGithubUserId(githubUser.id());
                user.setGithubUsername(githubUser.login());
                user.setEncryptedPat(patEncryptionService.encrypt(token));
                return response(userRepository.saveAndFlush(user));
            });
        } catch (DataIntegrityViolationException | OptimisticLockingFailureException exception) {
            throw new ApiException(HttpStatus.CONFLICT, "github_account_mismatch",
                    "The GitHub connection changed or is already associated with another account");
        }
    }

    @Transactional
    public void disconnect(long userId) {
        User user = findUserForUpdate(userId);
        user.setEncryptedPat(null);
        userRepository.saveAndFlush(user);
    }

    private User findUser(long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "The requested resource was not found"));
    }

    private User findUserForUpdate(long userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "The requested resource was not found"));
    }

    private GitHubConnectionResponse response(User user) {
        return new GitHubConnectionResponse(
                user.getEncryptedPat() != null && !user.getEncryptedPat().isBlank(),
                user.getGithubUserId(), user.getGithubUsername());
    }
}
