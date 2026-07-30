package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.AuthSessionService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/session")
public class AuthSessionController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthSessionService authSessionService;

    public AuthSessionController(AuthSessionService authSessionService) {
        this.authSessionService = authSessionService;
    }

    @GetMapping
    public ResponseEntity<AuthenticatedPrincipal> current(Authentication authentication) {
        return ResponseEntity.ok((AuthenticatedPrincipal) authentication.getPrincipal());
    }

    @DeleteMapping
    public ResponseEntity<Void> logout(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        if (authorization.startsWith(BEARER_PREFIX)) {
            authSessionService.revoke(authorization.substring(BEARER_PREFIX.length()).trim());
        }
        return ResponseEntity.noContent().build();
    }
}
