package com.sihe.emsbackend.service;

import com.sihe.emsbackend.dto.AuthSessionResponse;
import com.sihe.emsbackend.model.AuthSession;
import com.sihe.emsbackend.repository.AuthSessionRepository;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

@Service
public class AuthSessionService {

    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final AuthSessionRepository authSessionRepository;
    private final Duration sessionLifetime;

    public AuthSessionService(
            AuthSessionRepository authSessionRepository,
            @Value("${app.auth.session-hours:1}") long sessionHours
    ) {
        if (sessionHours <= 0) {
            throw new IllegalArgumentException("app.auth.session-hours must be greater than zero");
        }
        this.authSessionRepository = authSessionRepository;
        this.sessionLifetime = Duration.ofHours(sessionHours);
    }

    @Transactional
    public AuthSessionResponse issueSession(String principalType, Long principalId, String email) {
        return issueSession(principalType, principalId, email, null);
    }

    @Transactional
    public AuthSessionResponse issueSession(String principalType, Long principalId, String email, Object profile) {
        String normalizedType = normalizeType(principalType);
        String rawToken = generateToken();
        Instant now = Instant.now();
        Instant expiresAt = now.plus(sessionLifetime);

        AuthSession session = new AuthSession();
        session.setTokenHash(hashToken(rawToken));
        session.setPrincipalType(normalizedType);
        session.setPrincipalId(principalId);
        session.setEmail(email);
        session.setCreatedAt(now);
        session.setExpiresAt(expiresAt);
        authSessionRepository.save(session);

        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(principalId, normalizedType, email);
        return new AuthSessionResponse(rawToken, expiresAt, principal, profile);
    }

    @Transactional(readOnly = true)
    public Optional<AuthenticatedPrincipal> authenticate(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 512) {
            return Optional.empty();
        }

        return authSessionRepository
                .findByTokenHashAndRevokedAtIsNullAndExpiresAtAfter(hashToken(rawToken), Instant.now())
                .map(session -> new AuthenticatedPrincipal(
                        session.getPrincipalId(),
                        session.getPrincipalType(),
                        session.getEmail()
                ));
    }

    @Transactional
    public void revoke(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 512) {
            return;
        }

        authSessionRepository.findByTokenHashAndRevokedAtIsNull(hashToken(rawToken))
                .ifPresent(session -> {
                    session.setRevokedAt(Instant.now());
                    authSessionRepository.save(session);
                });
    }

    @Transactional
    public int deleteExpiredOrRevokedSessions() {
        return authSessionRepository.deleteExpiredOrRevoked(Instant.now());
    }

    @Transactional
    public int revokePrincipalSessions(String principalType, Long principalId) {
        return authSessionRepository.revokePrincipalSessions(
                normalizeType(principalType),
                principalId,
                Instant.now()
        );
    }

    static String hashToken(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8));
            StringBuilder value = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                value.append(String.format(Locale.ROOT, "%02x", item & 0xff));
            }
            return value.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String normalizeType(String principalType) {
        if (principalType == null) {
            throw new IllegalArgumentException("Principal type is required");
        }
        String normalized = principalType.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("USER") && !normalized.equals("HOST") && !normalized.equals("ADMIN")) {
            throw new IllegalArgumentException("Unsupported principal type");
        }
        return normalized;
    }
}
