package com.sihe.emsbackend.dto;

import com.sihe.emsbackend.security.AuthenticatedPrincipal;

import java.time.Instant;

public class AuthSessionResponse {

    private final String accessToken;
    private final Instant expiresAt;
    private final AuthenticatedPrincipal principal;
    private final Object profile;

    public AuthSessionResponse(String accessToken, Instant expiresAt, AuthenticatedPrincipal principal) {
        this(accessToken, expiresAt, principal, null);
    }

    public AuthSessionResponse(String accessToken, Instant expiresAt, AuthenticatedPrincipal principal, Object profile) {
        this.accessToken = accessToken;
        this.expiresAt = expiresAt;
        this.principal = principal;
        this.profile = profile;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public AuthenticatedPrincipal getPrincipal() {
        return principal;
    }

    public Object getProfile() {
        return profile;
    }
}
