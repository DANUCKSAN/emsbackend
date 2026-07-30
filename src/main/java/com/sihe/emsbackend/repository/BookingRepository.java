// src/main/java/com/sihe/emsbackend/repository/BookingRepository.java
package com.sihe.emsbackend.repository;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {
    List<Booking> findByUser(User user);
    List<Booking> findByUserOrderByCreatedAtDesc(User user);
    List<Booking> findByEventId(Long eventId);
    List<Booking> findByEventHostId(Long hostId);
    List<Booking> findByEventIdAndStatusIgnoreCase(Long eventId, String status);
    List<Booking> findByEventIdAndStatusIn(Long eventId, List<String> statuses);
    List<Booking> findByStatusAndPaymentExpiresAtBefore(String status, LocalDateTime cutoff);
    Optional<Booking> findByUserIdAndClientRequestId(Long userId, String clientRequestId);
    Optional<Booking> findByStripeCheckoutSessionId(String stripeCheckoutSessionId);
    Optional<Booking> findByStripePaymentIntentId(String stripePaymentIntentId);
    boolean existsByEventIdAndUserIdAndStatusIn(Long eventId, Long userId, List<String> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.stripeCheckoutSessionId = :sessionId")
    Optional<Booking> findByStripeCheckoutSessionIdForUpdate(@Param("sessionId") String sessionId);
}
