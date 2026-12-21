package com.prince.codereview.auth;

import jakarta.validation.Valid;
import com.prince.codereview.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/github/connection")
public class GitHubConnectionController {

    private final GitHubConnectionService connectionService;
    private final CurrentUser currentUser;

    public GitHubConnectionController(GitHubConnectionService connectionService, CurrentUser currentUser) {
        this.connectionService = connectionService;
        this.currentUser = currentUser;
    }

    @GetMapping
    public GitHubConnectionResponse status(@AuthenticationPrincipal Jwt jwt) {
        return connectionService.status(currentUser.id(jwt));
    }

    @PutMapping
    public GitHubConnectionResponse connect(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ConnectGitHubRequest request) {
        return connectionService.connect(currentUser.id(jwt), request.token());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@AuthenticationPrincipal Jwt jwt) {
        connectionService.disconnect(currentUser.id(jwt));
    }
}
