package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.dto.AuthSessionResponse;
import com.sihe.emsbackend.dto.LoginRequest;
import com.sihe.emsbackend.dto.MfaChallengeResponse;
import com.sihe.emsbackend.dto.MfaVerifyRequest;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.MfaDeliveryException;
import com.sihe.emsbackend.exception.MfaRateLimitException;
import com.sihe.emsbackend.exception.UserNotFoundException;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.service.AuthSessionService;
import com.sihe.emsbackend.service.MfaService;
import com.sihe.emsbackend.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AuthController {
    private final UserService userService;
    private final MfaService mfaService;
    private final AuthSessionService authSessionService;

    public AuthController(
            UserService userService,
            MfaService mfaService,
            AuthSessionService authSessionService
    ) {
        this.userService = userService;
        this.mfaService = mfaService;
        this.authSessionService = authSessionService;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest loginRequest) {
        try {
            User user = userService.login(loginRequest);
            MfaChallengeResponse challenge = mfaService.createChallengeForUser(user);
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
    public ResponseEntity<?> verifyMfa(@Valid @RequestBody MfaVerifyRequest verifyRequest) {
        try {
            String email = mfaService.getEmailForChallenge(verifyRequest.getChallengeId(), "USER");
            User user = userService.getApprovedUserByEmailForUpdate(email);
            mfaService.verifyChallengeOrThrow(
                    verifyRequest.getChallengeId(),
                    verifyRequest.getCode(),
                    "USER",
                    user.getId()
            );
            AuthSessionResponse response = authSessionService.issueSession("USER", user.getId(), user.getEmail(), user);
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
