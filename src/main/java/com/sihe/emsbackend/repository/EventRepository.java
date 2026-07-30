package com.sihe.emsbackend.repository;

import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface EventRepository extends JpaRepository<Event, Long> {
    List<Event> findByHost(Host host);
    List<Event> findByHostId(Long hostId);
    List<Event> findByStatus(String status);
    List<Event> findByApprovalStatus(String approvalStatus);
    List<Event> findByApprovalStatusAndStatus(String approvalStatus, String status);
    List<Event> findByApprovalStatusAndStatusAndDateGreaterThanEqualOrderByDateAsc(
            String approvalStatus,
            String status,
            java.time.LocalDate date
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    Optional<Event> findByIdForUpdate(@Param("id") Long id);
}
