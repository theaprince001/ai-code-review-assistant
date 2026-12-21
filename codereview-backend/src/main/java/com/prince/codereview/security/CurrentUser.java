package com.prince.codereview.security;

import com.prince.codereview.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
public class CurrentUser {

    public long id(Jwt jwt) {
        try {
            long id = Long.parseLong(jwt.getSubject());
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // A valid application token always uses the persisted user ID as its subject.
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_token", "Authentication is required");
    }
}
