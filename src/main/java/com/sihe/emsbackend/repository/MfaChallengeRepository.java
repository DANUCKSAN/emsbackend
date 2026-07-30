package com.sihe.emsbackend.repository;

import com.sihe.emsbackend.model.MfaChallenge;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MfaChallengeRepository extends JpaRepository<MfaChallenge, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select challenge from MfaChallenge challenge where challenge.id = :id")
    Optional<MfaChallenge> findByIdForUpdate(@Param("id") String id);

    List<MfaChallenge> findByPrincipalTypeAndPrincipalIdAndConsumedFalse(String principalType, Long principalId);

    Optional<MfaChallenge> findTopByPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
            String principalType,
            Long principalId
    );
}
