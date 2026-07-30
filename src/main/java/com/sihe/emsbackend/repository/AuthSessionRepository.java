package com.sihe.emsbackend.repository;

import com.sihe.emsbackend.model.AuthSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface AuthSessionRepository extends JpaRepository<AuthSession, Long> {

    Optional<AuthSession> findByTokenHashAndRevokedAtIsNullAndExpiresAtAfter(String tokenHash, Instant now);

    Optional<AuthSession> findByTokenHashAndRevokedAtIsNull(String tokenHash);

    @Modifying
    @Query("delete from AuthSession session where session.expiresAt < :cutoff or session.revokedAt is not null")
    int deleteExpiredOrRevoked(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("update AuthSession session set session.revokedAt = :revokedAt "
            + "where session.principalType = :principalType and session.principalId = :principalId "
            + "and session.revokedAt is null")
    int revokePrincipalSessions(
            @Param("principalType") String principalType,
            @Param("principalId") Long principalId,
            @Param("revokedAt") Instant revokedAt
    );
}
