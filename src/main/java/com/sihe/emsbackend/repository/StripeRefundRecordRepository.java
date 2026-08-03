package com.sihe.emsbackend.repository;

import com.sihe.emsbackend.model.StripeRefundRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StripeRefundRecordRepository extends JpaRepository<StripeRefundRecord, String> {
    List<StripeRefundRecord> findByBookingId(Long bookingId);
}
