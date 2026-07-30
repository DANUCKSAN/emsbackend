package com.sihe.emsbackend.service;

import com.sihe.emsbackend.dto.AuthSessionResponse;
import com.sihe.emsbackend.model.AuthSession;
import com.sihe.emsbackend.repository.AuthSessionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AuthSessionServiceTests {

    @Autowired
    private AuthSessionService authSessionService;

    @Autowired
    private AuthSessionRepository authSessionRepository;

    @AfterEach
    void cleanUp() {
        authSessionRepository.deleteAll();
    }

    @Test
    void persistsOnlyTheTokenHashAndHonoursExpiryAndRevocation() {
        Instant beforeIssue = Instant.now();

        AuthSessionResponse issued = authSessionService.issueSession("user", 42L, "person@example.com");

        AuthSession stored = authSessionRepository.findAll().get(0);
        assertThat(issued.getAccessToken()).isNotBlank();
        assertThat(stored.getTokenHash())
                .isNotEqualTo(issued.getAccessToken())
                .isEqualTo(AuthSessionService.hashToken(issued.getAccessToken()))
                .hasSize(64);
        assertThat(issued.getExpiresAt()).isAfter(beforeIssue.plusSeconds(59 * 60));
        assertThat(issued.getExpiresAt()).isBefore(beforeIssue.plusSeconds(61 * 60));
        assertThat(authSessionService.authenticate(issued.getAccessToken()))
                .get()
                .extracting(principal -> principal.getId(), principal -> principal.getType(), principal -> principal.getEmail())
                .containsExactly(42L, "USER", "person@example.com");

        authSessionService.revoke(issued.getAccessToken());

        assertThat(authSessionService.authenticate(issued.getAccessToken())).isEmpty();
    }

    @Test
    void revokesEverySessionWhenAnAccountIsBlocked() {
        AuthSessionResponse first = authSessionService.issueSession("USER", 42L, "person@example.com");
        AuthSessionResponse second = authSessionService.issueSession("USER", 42L, "person@example.com");
        AuthSessionResponse other = authSessionService.issueSession("HOST", 42L, "host@example.com");

        assertThat(authSessionService.revokePrincipalSessions("USER", 42L)).isEqualTo(2);

        assertThat(authSessionService.authenticate(first.getAccessToken())).isEmpty();
        assertThat(authSessionService.authenticate(second.getAccessToken())).isEmpty();
        assertThat(authSessionService.authenticate(other.getAccessToken())).isPresent();
    }
}
