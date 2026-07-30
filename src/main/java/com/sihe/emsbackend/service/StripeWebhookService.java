package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.StripeWebhookEvent;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.StripeWebhookEventRepository;
import com.stripe.model.Refund;
import com.stripe.model.StripeObject;
import com.stripe.model.checkout.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;

@Service
public class StripeWebhookService {

    private static final Set<String> CHECKOUT_EVENT_TYPES = Set.of(
            "checkout.session.completed",
            "checkout.session.async_payment_succeeded",
            "checkout.session.expired",
            "checkout.session.async_payment_failed"
    );
    private static final Set<String> REFUND_EVENT_TYPES = Set.of(
            "refund.created",
            "refund.updated",
            "refund.failed"
    );

    private final StripeWebhookEventRepository webhookEventRepository;
    private final BookingRepository bookingRepository;
    private final BookingReservationService bookingReservationService;

    public StripeWebhookService(
            StripeWebhookEventRepository webhookEventRepository,
            BookingRepository bookingRepository,
            BookingReservationService bookingReservationService
    ) {
        this.webhookEventRepository = webhookEventRepository;
        this.bookingRepository = bookingRepository;
        this.bookingReservationService = bookingReservationService;
    }

    @Transactional
    public ProcessingResult process(com.stripe.model.Event stripeEvent) {
        if (stripeEvent == null || stripeEvent.getId() == null || stripeEvent.getType() == null) {
            throw new WebhookProcessingException("Stripe webhook event is missing its identity or type");
        }
        if (webhookEventRepository.existsById(stripeEvent.getId())) {
            return ProcessingResult.DUPLICATE;
        }

        String type = stripeEvent.getType();
        if (!CHECKOUT_EVENT_TYPES.contains(type) && !REFUND_EVENT_TYPES.contains(type)) {
            // Unsupported events are deliberately ignored and not represented as
            // successfully processed business events in the local ledger.
            return ProcessingResult.IGNORED;
        }

        StripeObject object = stripeEvent.getDataObjectDeserializer()
                .getObject()
                .orElseThrow(() -> new WebhookProcessingException(
                        "Stripe webhook payload could not be deserialized for " + type
                ));

        if (CHECKOUT_EVENT_TYPES.contains(type)) {
            if (!(object instanceof Session session)) {
                throw new WebhookProcessingException(
                        "Stripe webhook object did not match expected Checkout Session for " + type
                );
            }
            processCheckoutEvent(type, session);
        } else {
            if (!(object instanceof Refund refund)) {
                throw new WebhookProcessingException(
                        "Stripe webhook object did not match expected Refund for " + type
                );
            }
            processRefundEvent(refund);
        }

        StripeWebhookEvent processed = new StripeWebhookEvent();
        processed.setId(stripeEvent.getId());
        processed.setType(type);
        processed.setProcessedAt(LocalDateTime.now(ZoneOffset.UTC));
        webhookEventRepository.saveAndFlush(processed);
        return ProcessingResult.PROCESSED;
    }

    private void processCheckoutEvent(String type, Session session) {
        if (session.getId() == null || session.getId().isBlank()) {
            throw new WebhookProcessingException("Checkout Session webhook is missing its Session id");
        }
        if (bookingRepository.findByStripeCheckoutSessionId(session.getId()).isEmpty()) {
            throw new WebhookProcessingException(
                    "Checkout Session webhook did not match a local booking"
            );
        }

        switch (type) {
            case "checkout.session.completed" -> {
                // Delayed payment methods can complete Checkout before payment is
                // final; their later async event performs the state transition.
                if (isPaid(session)) {
                    confirmPayment(session);
                }
            }
            case "checkout.session.async_payment_succeeded" -> {
                if (!isPaid(session)) {
                    throw new WebhookProcessingException(
                            "Async payment succeeded event did not contain a paid Checkout Session"
                    );
                }
                confirmPayment(session);
            }
            case "checkout.session.expired" ->
                    bookingReservationService.expirePayment(session.getId(), "EXPIRED");
            case "checkout.session.async_payment_failed" ->
                    bookingReservationService.expirePayment(session.getId(), "FAILED");
            default -> throw new WebhookProcessingException("Unsupported Checkout event type " + type);
        }
    }

    private void processRefundEvent(Refund refund) {
        String paymentIntentId = refund.getPaymentIntent();
        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            throw new WebhookProcessingException("Refund webhook is missing its PaymentIntent id");
        }
        Booking booking = bookingRepository.findByStripePaymentIntentId(paymentIntentId)
                .orElseThrow(() -> new WebhookProcessingException(
                        "Refund webhook did not match a local booking"
                ));
        bookingReservationService.recordRefund(
                booking.getId(),
                refund.getId(),
                refund.getStatus(),
                refund.getAmount(),
                false,
                booking.getCancellationReason()
        );
    }

    private void confirmPayment(Session session) {
        bookingReservationService.confirmPayment(
                session.getId(),
                session.getPaymentIntent(),
                session.getAmountTotal(),
                session.getCurrency()
        );
    }

    private boolean isPaid(Session session) {
        return "paid".equalsIgnoreCase(session.getPaymentStatus())
                || "no_payment_required".equalsIgnoreCase(session.getPaymentStatus());
    }

    public enum ProcessingResult {
        PROCESSED,
        DUPLICATE,
        IGNORED
    }

    public static class WebhookProcessingException extends RuntimeException {
        public WebhookProcessingException(String message) {
            super(message);
        }
    }
}
