package com.prince.codereview.repositoryapi;

import com.prince.codereview.api.PageResponse;
import com.prince.codereview.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/repositories")
public class RepositoryController {

    private final RepositoryManagementService repositoryService;
    private final CurrentUser currentUser;

    public RepositoryController(RepositoryManagementService repositoryService, CurrentUser currentUser) {
        this.repositoryService = repositoryService;
        this.currentUser = currentUser;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RepositoryRegistrationResponse register(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RegisterRepositoryRequest request) {
        return repositoryService.register(currentUser.id(jwt), request.fullName());
    }

    @GetMapping
    public PageResponse<RepositoryListItem> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        return repositoryService.list(currentUser.id(jwt), page, size, sort);
    }

    @GetMapping("/{repositoryId}")
    public RepositoryResponse details(@AuthenticationPrincipal Jwt jwt, @PathVariable long repositoryId) {
        return repositoryService.details(currentUser.id(jwt), repositoryId);
    }

    @PutMapping("/{repositoryId}/activation")
    public RepositoryResponse activation(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long repositoryId,
            @Valid @RequestBody ActivationRequest request) {
        return repositoryService.setActive(currentUser.id(jwt), repositoryId, request.active());
    }

    @GetMapping("/{repositoryId}/webhook-setup")
    public WebhookSetupResponse webhookSetup(@AuthenticationPrincipal Jwt jwt, @PathVariable long repositoryId) {
        return repositoryService.webhookSetup(currentUser.id(jwt), repositoryId);
    }

    @PostMapping("/{repositoryId}/webhook-secret")
    public WebhookSecretResponse rotateWebhookSecret(@AuthenticationPrincipal Jwt jwt, @PathVariable long repositoryId) {
        return new WebhookSecretResponse(repositoryService.rotateWebhookSecret(currentUser.id(jwt), repositoryId));
    }

    public record WebhookSecretResponse(String secret) {
        @Override
        public String toString() {
            return "WebhookSecretResponse{secret='[omitted]'}";
        }
    }
}
