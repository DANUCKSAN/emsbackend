package com.sihe.emsbackend.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReservationExpiryJob {

    private final StripePaymentService stripePaymentService;

    public ReservationExpiryJob(StripePaymentService stripePaymentService) {
        this.stripePaymentService = stripePaymentService;
    }

    @Scheduled(fixedDelayString = "${app.booking.expiry-scan-ms:60000}")
    public void releaseExpiredReservations() {
        stripePaymentService.expireStaleCheckouts();
    }
}
