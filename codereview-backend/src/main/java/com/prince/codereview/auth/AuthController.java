package com.prince.codereview.auth;

import jakarta.validation.Valid;
import com.prince.codereview.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final CurrentUser currentUser;

    public AuthController(AuthService authService, CurrentUser currentUser) {
        this.authService = authService;
        this.currentUser = currentUser;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @PostMapping("/legacy-claim")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse claimLegacyAccount(@Valid @RequestBody LegacyClaimRequest request) {
        return authService.claimLegacyAccount(request);
    }

    @GetMapping("/me")
    public UserProfileResponse profile(@AuthenticationPrincipal Jwt jwt) {
        return authService.profile(currentUser.id(jwt));
    }
}
