package com.sihe.emsbackend.service;

import com.sihe.emsbackend.dto.MfaChallengeResponse;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.MfaRateLimitException;
import com.sihe.emsbackend.model.Admin;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.model.MfaChallenge;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.MfaChallengeRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class MfaService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String INVALID_CODE_MESSAGE = "Invalid or expired verification code";

    private final MfaChallengeRepository mfaChallengeRepository;
    private final MfaDeliveryService mfaDeliveryService;
    private final PasswordEncoder passwordEncoder;
    private final int codeLength;
    private final int expiryMinutes;
    private final int maxAttempts;
    private final long resendCooldownSeconds;

    public MfaService(
            MfaChallengeRepository mfaChallengeRepository,
            MfaDeliveryService mfaDeliveryService,
            PasswordEncoder passwordEncoder,
            @Value("${app.mfa.code-length:6}") int codeLength,
            @Value("${app.mfa.expiry-minutes:10}") int expiryMinutes,
            @Value("${app.mfa.max-attempts:5}") int maxAttempts,
            @Value("${app.mfa.resend-cooldown-seconds:60}") long resendCooldownSeconds
    ) {
        if (codeLength < 4 || codeLength > 8) {
            throw new IllegalArgumentException("app.mfa.code-length must be between 4 and 8");
        }
        if (expiryMinutes <= 0 || maxAttempts <= 0 || resendCooldownSeconds < 0) {
            throw new IllegalArgumentException("MFA expiry/max-attempts must be positive and cooldown cannot be negative");
        }
        this.mfaChallengeRepository = mfaChallengeRepository;
        this.mfaDeliveryService = mfaDeliveryService;
        this.passwordEncoder = passwordEncoder;
        this.codeLength = codeLength;
        this.expiryMinutes = expiryMinutes;
        this.maxAttempts = maxAttempts;
        this.resendCooldownSeconds = resendCooldownSeconds;
    }

    @Transactional
    public MfaChallengeResponse createChallengeForUser(User user) {
        return createChallenge("USER", user.getId(), user.getEmail());
    }

    @Transactional
    public MfaChallengeResponse createChallengeForHost(Host host) {
        return createChallenge("HOST", host.getId(), host.getEmail());
    }

    @Transactional
    public MfaChallengeResponse createChallengeForAdmin(Admin admin) {
        return createChallenge("ADMIN", admin.getId(), admin.getEmail());
    }

    @Transactional(noRollbackFor = InvalidCredentialsException.class)
    public void verifyChallengeOrThrow(String challengeId, String code, String principalType, Long principalId) {
        MfaChallenge challenge = getChallengeForUpdateOrThrow(challengeId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        if (challenge.isConsumed()
                || challenge.getExpiresAt() == null
                || !challenge.getExpiresAt().isAfter(now)
                || !principalType.equals(challenge.getPrincipalType())
                || !principalId.equals(challenge.getPrincipalId())) {
            consumeIfExpired(challenge, now);
            throw new InvalidCredentialsException(INVALID_CODE_MESSAGE);
        }

        if (code == null || code.isBlank() || !passwordEncoder.matches(code, challenge.getCodeHash())) {
            challenge.setFailedAttempts(challenge.getFailedAttempts() + 1);
            if (challenge.getFailedAttempts() >= maxAttempts) {
                challenge.setConsumed(true);
            }
            mfaChallengeRepository.save(challenge);
            throw new InvalidCredentialsException(INVALID_CODE_MESSAGE);
        }

        challenge.setConsumed(true);
        mfaChallengeRepository.save(challenge);
    }

    @Transactional(readOnly = true, noRollbackFor = InvalidCredentialsException.class)
    public String getEmailForChallenge(String challengeId, String principalType) {
        MfaChallenge challenge = getChallengeOrThrow(challengeId);
        if (challenge.isConsumed()
                || challenge.getExpiresAt() == null
                || !challenge.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))
                || !principalType.equals(challenge.getPrincipalType())) {
            throw new InvalidCredentialsException(INVALID_CODE_MESSAGE);
        }
        return challenge.getEmail();
    }

    private MfaChallengeResponse createChallenge(String principalType, Long principalId, String email) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        enforceResendCooldown(principalType, principalId, now);
        expireExistingChallenges(principalType, principalId);

        String code = generateCode();
        LocalDateTime expiresAt = now.plusMinutes(expiryMinutes);

        MfaChallenge challenge = new MfaChallenge();
        challenge.setId(UUID.randomUUID().toString());
        challenge.setPrincipalType(principalType);
        challenge.setPrincipalId(principalId);
        challenge.setEmail(email);
        challenge.setCodeHash(passwordEncoder.encode(code));
        challenge.setExpiresAt(expiresAt);
        challenge.setConsumed(false);
        challenge.setFailedAttempts(0);
        challenge.setCreatedAt(now);

        mfaChallengeRepository.save(challenge);
        MfaDeliveryService.DeliveryReceipt deliveryReceipt =
                mfaDeliveryService.sendLoginCode(email, code, principalType);

        return new MfaChallengeResponse(
                challenge.getId(),
                expiresAt,
                "EMAIL",
                maskEmail(deliveryReceipt.recipientEmail()),
                "A verification code was sent to your email."
        );
    }

    private void expireExistingChallenges(String principalType, Long principalId) {
        List<MfaChallenge> activeChallenges = mfaChallengeRepository
                .findByPrincipalTypeAndPrincipalIdAndConsumedFalse(principalType, principalId);
        activeChallenges.forEach(challenge -> challenge.setConsumed(true));
        if (!activeChallenges.isEmpty()) {
            mfaChallengeRepository.saveAll(activeChallenges);
        }
    }

    private void enforceResendCooldown(String principalType, Long principalId, LocalDateTime now) {
        if (resendCooldownSeconds == 0) {
            return;
        }

        mfaChallengeRepository.findTopByPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(principalType, principalId)
                .ifPresent(latest -> {
                    LocalDateTime createdAt = latest.getCreatedAt();
                    if (createdAt != null) {
                        long elapsed = Math.max(Duration.between(createdAt, now).getSeconds(), 0);
                        if (elapsed < resendCooldownSeconds) {
                            throw new MfaRateLimitException(resendCooldownSeconds - elapsed);
                        }
                    }
                });
    }

    private MfaChallenge getChallengeOrThrow(String challengeId) {
        if (challengeId == null || challengeId.isBlank()) {
            throw new InvalidCredentialsException(INVALID_CODE_MESSAGE);
        }
        return mfaChallengeRepository.findById(challengeId)
                .orElseThrow(() -> new InvalidCredentialsException(INVALID_CODE_MESSAGE));
    }

    private MfaChallenge getChallengeForUpdateOrThrow(String challengeId) {
        if (challengeId == null || challengeId.isBlank()) {
            throw new InvalidCredentialsException(INVALID_CODE_MESSAGE);
        }
        return mfaChallengeRepository.findByIdForUpdate(challengeId)
                .orElseThrow(() -> new InvalidCredentialsException(INVALID_CODE_MESSAGE));
    }

    @Transactional
    public void consumeActiveChallenges(String principalType, Long principalId) {
        expireExistingChallenges(principalType, principalId);
    }

    private void consumeIfExpired(MfaChallenge challenge, LocalDateTime now) {
        if (!challenge.isConsumed() && challenge.getExpiresAt() != null && !challenge.getExpiresAt().isAfter(now)) {
            challenge.setConsumed(true);
            mfaChallengeRepository.save(challenge);
        }
    }

    private String generateCode() {
        int upperBound = (int) Math.pow(10, codeLength);
        int value = SECURE_RANDOM.nextInt(upperBound);
        return String.format(Locale.ROOT, "%0" + codeLength + "d", value);
    }

    private String maskEmail(String email) {
        int atIndex = email == null ? -1 : email.indexOf('@');
        if (atIndex <= 1) {
            return atIndex == 1 ? "***" + email.substring(atIndex) : "***";
        }

        String localPart = email.substring(0, atIndex);
        String domain = email.substring(atIndex);
        return localPart.charAt(0) + "***" + localPart.charAt(localPart.length() - 1) + domain;
    }
}
