package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.dto.AuthSessionResponse;
import com.sihe.emsbackend.dto.HostLoginRequest;
import com.sihe.emsbackend.dto.HostUpdateRequest;
import com.sihe.emsbackend.dto.MfaChallengeResponse;
import com.sihe.emsbackend.dto.MfaVerifyRequest;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.MfaDeliveryException;
import com.sihe.emsbackend.exception.MfaRateLimitException;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.AuthSessionService;
import com.sihe.emsbackend.service.HostService;
import com.sihe.emsbackend.service.MfaService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/hosts")
public class HostController {

    private final HostService hostService;
    private final MfaService mfaService;
    private final AuthSessionService authSessionService;

    public HostController(
            HostService hostService,
            MfaService mfaService,
            AuthSessionService authSessionService
    ) {
        this.hostService = hostService;
        this.mfaService = mfaService;
        this.authSessionService = authSessionService;
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerHost(@Valid @RequestBody Host host) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(hostService.registerHost(host));
        } catch (Exception exception) {
            return ResponseEntity.badRequest().body(Map.of("error", "host_registration_failed"));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> loginHost(@Valid @RequestBody HostLoginRequest loginRequest) {
        try {
            Host host = hostService.loginOrThrow(loginRequest.getEmail(), loginRequest.getPassword());
            MfaChallengeResponse challenge = mfaService.createChallengeForHost(host);
            return ResponseEntity.ok(challenge);
        } catch (MfaDeliveryException exception) {
            return deliveryUnavailable();
        } catch (MfaRateLimitException exception) {
            return rateLimited(exception);
        } catch (InvalidCredentialsException exception) {
            return unauthorized();
        }
    }

    @PostMapping("/login/verify-mfa")
    @Transactional
    public ResponseEntity<?> verifyHostMfa(@Valid @RequestBody MfaVerifyRequest verifyRequest) {
        try {
            String email = mfaService.getEmailForChallenge(verifyRequest.getChallengeId(), "HOST");
            Host host = hostService.getApprovedHostByEmailForUpdate(email);
            mfaService.verifyChallengeOrThrow(
                    verifyRequest.getChallengeId(),
                    verifyRequest.getCode(),
                    "HOST",
                    host.getId()
            );
            AuthSessionResponse response = authSessionService.issueSession("HOST", host.getId(), host.getEmail(), host);
            return ResponseEntity.ok(response);
        } catch (InvalidCredentialsException exception) {
            return unauthorized();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateHost(
            @PathVariable Long id,
            @Valid @RequestBody HostUpdateRequest updatedHost,
            Authentication authentication
    ) {
        if (!canAccess(id, authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "access_denied"));
        }
        try {
            return ResponseEntity.ok(hostService.updateHost(id, updatedHost));
        } catch (Exception exception) {
            return ResponseEntity.badRequest().body(Map.of("error", "host_update_failed"));
        }
    }

    private boolean canAccess(Long id, Authentication authentication) {
        AuthenticatedPrincipal principal = (AuthenticatedPrincipal) authentication.getPrincipal();
        return "HOST".equals(principal.getType()) && principal.getId().equals(id);
    }

    private ResponseEntity<Map<String, String>> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", "invalid_credentials"));
    }

    private ResponseEntity<Map<String, String>> deliveryUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "mfa_delivery_unavailable"));
    }

    private ResponseEntity<Map<String, String>> rateLimited(MfaRateLimitException exception) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(exception.getRetryAfterSeconds()))
                .body(Map.of("error", "mfa_resend_too_soon"));
    }
}
