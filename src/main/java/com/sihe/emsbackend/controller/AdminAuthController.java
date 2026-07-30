package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.dto.AuthSessionResponse;
import com.sihe.emsbackend.dto.LoginRequest;
import com.sihe.emsbackend.dto.MfaChallengeResponse;
import com.sihe.emsbackend.dto.MfaVerifyRequest;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.MfaDeliveryException;
import com.sihe.emsbackend.exception.MfaRateLimitException;
import com.sihe.emsbackend.exception.UserNotFoundException;
import com.sihe.emsbackend.model.Admin;
import com.sihe.emsbackend.service.AdminService;
import com.sihe.emsbackend.service.AuthSessionService;
import com.sihe.emsbackend.service.MfaService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminAuthController {

    private final AdminService adminService;
    private final MfaService mfaService;
    private final AuthSessionService authSessionService;

    public AdminAuthController(
            AdminService adminService,
            MfaService mfaService,
            AuthSessionService authSessionService
    ) {
        this.adminService = adminService;
        this.mfaService = mfaService;
        this.authSessionService = authSessionService;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(
            @Valid @RequestBody Admin admin,
            @RequestHeader(value = "X-Admin-Setup-Token", required = false) String setupToken
    ) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(adminService.registerFirstAdmin(admin, setupToken));
        } catch (SecurityException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "admin_bootstrap_not_authorized"));
        } catch (IllegalStateException | DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "admin_already_configured"));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest loginRequest) {
        try {
            Admin admin = adminService.login(loginRequest);
            MfaChallengeResponse challenge = mfaService.createChallengeForAdmin(admin);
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
    public ResponseEntity<?> verifyMfa(@Valid @RequestBody MfaVerifyRequest verifyRequest) {
        try {
            String email = mfaService.getEmailForChallenge(verifyRequest.getChallengeId(), "ADMIN");
            Admin admin = adminService.getByEmail(email);
            mfaService.verifyChallengeOrThrow(
                    verifyRequest.getChallengeId(),
                    verifyRequest.getCode(),
                    "ADMIN",
                    admin.getId()
            );
            AuthSessionResponse response = authSessionService.issueSession("ADMIN", admin.getId(), admin.getEmail(), admin);
            return ResponseEntity.ok(response);
        } catch (InvalidCredentialsException | UserNotFoundException exception) {
            return unauthorized();
        }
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
