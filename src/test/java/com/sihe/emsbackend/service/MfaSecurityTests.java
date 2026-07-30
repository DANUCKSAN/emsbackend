package com.sihe.emsbackend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sihe.emsbackend.dto.MfaChallengeResponse;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.MfaDeliveryException;
import com.sihe.emsbackend.exception.MfaRateLimitException;
import com.sihe.emsbackend.model.MfaChallenge;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.MfaChallengeRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class MfaSecurityTests {

    @Autowired
    private MfaService mfaService;

    @Autowired
    private MfaDeliveryService mfaDeliveryService;

    @Autowired
    private MfaChallengeRepository mfaChallengeRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @AfterEach
    void cleanUp() {
        mfaChallengeRepository.deleteAll();
    }

    @Test
    void consumesChallengeAfterConfiguredFailedAttempts() {
        MfaChallenge challenge = new MfaChallenge();
        challenge.setId(UUID.randomUUID().toString());
        challenge.setPrincipalType("USER");
        challenge.setPrincipalId(7L);
        challenge.setEmail("person@example.com");
        challenge.setCodeHash(passwordEncoder.encode("123456"));
        challenge.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        challenge.setCreatedAt(LocalDateTime.now());
        mfaChallengeRepository.save(challenge);

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> mfaService.verifyChallengeOrThrow(
                    challenge.getId(),
                    "999999",
                    "USER",
                    7L
            )).isInstanceOf(InvalidCredentialsException.class);
        }

        MfaChallenge exhausted = mfaChallengeRepository.findById(challenge.getId()).orElseThrow();
        assertThat(exhausted.getFailedAttempts()).isEqualTo(5);
        assertThat(exhausted.isConsumed()).isTrue();
    }

    @Test
    void challengeResponseContainsNoVerificationCode() throws Exception {
        MfaChallengeResponse response = new MfaChallengeResponse(
                "challenge-id",
                LocalDateTime.now().plusMinutes(10),
                "EMAIL",
                "p***n@example.com",
                "A verification code was sent to your email."
        );

        var json = objectMapper.valueToTree(response);
        assertThat(json.has("code")).isFalse();
        assertThat(json.has("demoCode")).isFalse();
        assertThat(json.toString()).doesNotContain("123456");
    }

    @Test
    void disabledMailFailsClosed() {
        assertThatThrownBy(() -> mfaDeliveryService.sendLoginCode(
                "person@example.com",
                "123456",
                "USER"
        )).isInstanceOf(MfaDeliveryException.class);
    }

    @Test
    void resendCooldownUsesPersistedChallengeCreationTime() {
        MfaDeliveryService successfulDelivery = new MfaDeliveryService(null, true, "sender@example.com", 10) {
            @Override
            public void sendLoginCode(String email, String code, String principalType) {
                // The delivery boundary is intentionally replaced for this persistence-focused test.
            }
        };
        MfaService service = new MfaService(
                mfaChallengeRepository,
                successfulDelivery,
                passwordEncoder,
                6,
                10,
                5,
                60
        );
        User user = new User();
        user.setId(91L);
        user.setEmail("person@example.com");

        service.createChallengeForUser(user);

        assertThatThrownBy(() -> service.createChallengeForUser(user))
                .isInstanceOfSatisfying(MfaRateLimitException.class, exception ->
                        assertThat(exception.getRetryAfterSeconds()).isBetween(1L, 60L));
    }
}
