package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.checkout.SessionCreateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

@Service
public class StripePaymentService {

    private static final Logger log = LoggerFactory.getLogger(StripePaymentService.class);
    private static final int MINIMUM_CHECKOUT_EXPIRY_MINUTES = 31;
    private static final int MAXIMUM_CHECKOUT_EXPIRY_MINUTES = 24 * 60;

    private final BookingReservationService bookingReservationService;
    private final StripeGateway stripeGateway;

    @Value("${stripe.secret-key:}")
    private String stripeSecretKey;

    @Value("${app.frontend-url:http://localhost:5173}")
    private String frontendUrl;

    @Value("${stripe.checkout-expiration-minutes:35}")
    private int checkoutExpirationMinutes;

    public StripePaymentService(
            BookingReservationService bookingReservationService,
            StripeGateway stripeGateway
    ) {
        this.bookingReservationService = bookingReservationService;
        this.stripeGateway = stripeGateway;
    }

    public CheckoutResult createCheckout(
            Long userId,
            Long eventId,
            Integer quantity,
            List<String> selectedSeats,
            String clientRequestId
    ) {
        Booking booking = bookingReservationService.reserve(
                userId,
                eventId,
                quantity,
                selectedSeats,
                clientRequestId
        );

        if ("CONFIRMED".equals(booking.getStatus())
                && "NO_PAYMENT_REQUIRED".equals(booking.getPaymentStatus())) {
            return CheckoutResult.freeBooking(booking);
        }

        if ("CONFIRMED".equals(booking.getStatus()) && "PAID".equals(booking.getPaymentStatus())) {
            return CheckoutResult.completedBooking(booking);
        }

        if (!"PENDING_PAYMENT".equals(booking.getStatus())) {
            throw new IllegalStateException("This checkout attempt is no longer active. Please start again.");
        }

        if (booking.getStripeCheckoutSessionId() != null
                && booking.getStripeCheckoutUrl() != null
                && booking.getPaymentExpiresAt() != null
                && booking.getPaymentExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))) {
            return CheckoutResult.paidBooking(booking);
        }
        if (booking.getStripeCheckoutSessionId() != null) {
            return reconcileAttachedCheckoutForCreation(booking);
        }

        SessionCreateParams params;
        RequestOptions options;
        try {
            validCheckoutExpirationMinutes();
            Instant requestedExpiry = requestedExpiry(booking);
            params = buildCheckoutParams(booking, requestedExpiry);
            options = requestOptions("eventhub-checkout-" + booking.getReference());
        } catch (RuntimeException exception) {
            // No provider request was made, so releasing this local hold is safe.
            bookingReservationService.markCheckoutCreationFailed(booking.getId());
            throw new PaymentProviderException("Secure checkout is not configured correctly.", exception);
        }

        try {
            Session session = stripeGateway.createCheckout(params, options);
            LocalDateTime providerExpiresAt = providerExpiry(session);
            Booking saved = bookingReservationService.attachCheckout(
                    booking.getId(),
                    session.getId(),
                    session.getUrl(),
                    providerExpiresAt
            );
            return CheckoutResult.paidBooking(saved);
        } catch (StripeException | RuntimeException exception) {
            // Stripe may have accepted a timed-out request. Keep the hold so a
            // retry with the same idempotency key can recover the Session safely.
            throw new PaymentProviderException(
                    "Secure checkout could not be started. Retry with the same request key.",
                    exception
            );
        }
    }

    public CheckoutStatus reconcileCheckout(String sessionId, Long userId) {
        Booking owned = bookingReservationService.getOwnedCheckout(sessionId, userId);
        if ("PENDING_PAYMENT".equals(owned.getStatus())) {
            try {
                Session session = stripeGateway.retrieveCheckout(sessionId, requestOptions(null));
                if (isPaid(session)) {
                    owned = confirmPaidSession(session);
                } else if (isExpired(session)) {
                    owned = bookingReservationService.expirePayment(sessionId, "EXPIRED");
                }
            } catch (StripeException exception) {
                throw new PaymentProviderException("Payment status is temporarily unavailable.", exception);
            }
        }
        return CheckoutStatus.from(owned);
    }

    public CheckoutResult resumeCheckout(Long bookingId, Long userId) {
        Booking booking = bookingReservationService.getOwnedBookingCheckout(bookingId, userId);
        if ("CONFIRMED".equals(booking.getStatus())
                && "NO_PAYMENT_REQUIRED".equals(booking.getPaymentStatus())) {
            return CheckoutResult.freeBooking(booking);
        }
        if ("CONFIRMED".equals(booking.getStatus()) && "PAID".equals(booking.getPaymentStatus())) {
            return CheckoutResult.completedBooking(booking);
        }
        if (!"PENDING_PAYMENT".equals(booking.getStatus())) {
            throw new IllegalStateException("This checkout is no longer active. Please start a new booking.");
        }
        if (booking.getStripeCheckoutSessionId() == null
                || booking.getStripeCheckoutSessionId().isBlank()) {
            throw new IllegalStateException("This checkout cannot be resumed yet. Retry the original request.");
        }
        return reconcileAttachedCheckoutForCreation(booking);
    }

    private CheckoutResult reconcileAttachedCheckoutForCreation(Booking booking) {
        try {
            Session session = stripeGateway.retrieveCheckout(
                    booking.getStripeCheckoutSessionId(), requestOptions(null)
            );
            if (isPaid(session)) {
                Booking confirmed = confirmPaidSession(session);
                if ("CONFIRMED".equals(confirmed.getStatus())
                        && "PAID".equals(confirmed.getPaymentStatus())) {
                    return CheckoutResult.completedBooking(confirmed);
                }
                throw new IllegalStateException(
                        "Payment was received but this booking requires manual review."
                );
            }
            if (isExpired(session)) {
                bookingReservationService.expirePayment(session.getId(), "EXPIRED");
                throw new IllegalStateException("This checkout expired. Start again with a new request key.");
            }
            if (isOpen(session) && session.getUrl() != null && session.getExpiresAt() != null) {
                Booking refreshed = bookingReservationService.attachCheckout(
                        booking.getId(),
                        session.getId(),
                        session.getUrl(),
                        providerExpiry(session)
                );
                return CheckoutResult.paidBooking(refreshed);
            }
            throw new IllegalStateException(
                    "This checkout is awaiting a final payment result and cannot be restarted."
            );
        } catch (StripeException exception) {
            throw new PaymentProviderException("Payment status is temporarily unavailable.", exception);
        }
    }

    /**
     * Reconciles locally overdue holds against Stripe. Inventory is released only
     * after Stripe proves the Session expired; provider failures leave the hold
     * intact for the next scheduled retry.
     */
    public ExpirySweepResult expireStaleCheckouts() {
        int paid = 0;
        int expired = 0;
        int deferred = 0;
        int providerFailures = 0;

        List<BookingReservationService.ExpiredCheckoutCandidate> candidates =
                bookingReservationService.findExpiredCheckoutCandidates();
        for (BookingReservationService.ExpiredCheckoutCandidate candidate : candidates) {
            if (candidate.checkoutSessionId() == null || candidate.checkoutSessionId().isBlank()) {
                // An ambiguous provider timeout can leave a real Session
                // unlinked. Retain it through the provider expiry plus a safety
                // window, then recover the inventory under a booking row lock.
                if (bookingReservationService.expireUnlinkedCheckoutAfterSafetyWindow(
                        candidate.bookingId()
                )) {
                    expired++;
                    log.warn(
                            "Released safely expired unlinked checkout bookingReference={}",
                            candidate.reference()
                    );
                } else {
                    deferred++;
                    log.warn("Deferred expiry for unlinked checkout bookingReference={}", candidate.reference());
                }
                continue;
            }

            try {
                Session session = stripeGateway.retrieveCheckout(
                        candidate.checkoutSessionId(), requestOptions(null)
                );
                if (isPaid(session)) {
                    confirmPaidSession(session);
                    paid++;
                    continue;
                }

                if (!isExpired(session) && isOpen(session)) {
                    session = stripeGateway.expireCheckout(
                            session,
                            requestOptions("eventhub-expire-" + candidate.checkoutSessionId())
                    );
                }

                if (isExpired(session)) {
                    bookingReservationService.expirePayment(candidate.checkoutSessionId(), "EXPIRED");
                    expired++;
                } else {
                    // Completed asynchronous sessions can still settle later.
                    deferred++;
                }
            } catch (StripeException exception) {
                providerFailures++;
                log.warn(
                        "Stripe expiry reconciliation failed; inventory retained bookingReference={}",
                        candidate.reference(),
                        exception
                );
            } catch (RuntimeException exception) {
                deferred++;
                log.error(
                        "Checkout expiry transition failed; inventory retained bookingReference={}",
                        candidate.reference(),
                        exception
                );
            }
        }
        return new ExpirySweepResult(candidates.size(), paid, expired, deferred, providerFailures);
    }

    public Booking cancelAndRefundUser(Long bookingId, Long userId, String reason) {
        BookingReservationService.CancellationSnapshot snapshot =
                bookingReservationService.getUserCancellation(bookingId, userId);
        if ("NO_PAYMENT_REQUIRED".equals(snapshot.paymentStatus()) || snapshot.amountMinor() == 0) {
            return bookingReservationService.cancelFreeBooking(bookingId, userId, reason);
        }
        return createRefund(snapshot, normalizedReason(reason, "Customer cancellation"));
    }

    public Booking refundForHost(Long bookingId, Long hostId, String reason) {
        BookingReservationService.CancellationSnapshot snapshot =
                bookingReservationService.getHostRefund(bookingId, hostId);
        if ("NO_PAYMENT_REQUIRED".equals(snapshot.paymentStatus()) || snapshot.amountMinor() == 0) {
            return bookingReservationService.cancelHostFreeBooking(
                    bookingId,
                    hostId,
                    normalizedReason(reason, "Event organiser cancellation")
            );
        }
        return createRefund(snapshot, normalizedReason(reason, "Event organiser refund"));
    }

    public EventCancellationAction cancelBookingForEvent(Long bookingId, Long hostId, String reason) {
        BookingReservationService.CancellationSnapshot snapshot =
                bookingReservationService.getHostEventCancellation(bookingId, hostId);

        if ("REFUNDED".equalsIgnoreCase(snapshot.refundStatus())
                || "REFUNDED".equalsIgnoreCase(snapshot.bookingStatus())) {
            return new EventCancellationAction(
                    snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.ALREADY_SETTLED
            );
        }

        if ("PENDING_PAYMENT".equalsIgnoreCase(snapshot.bookingStatus())) {
            return cancelPendingCheckout(snapshot, hostId, reason);
        }

        if ("CONFIRMED".equalsIgnoreCase(snapshot.bookingStatus())
                && ("NO_PAYMENT_REQUIRED".equalsIgnoreCase(snapshot.paymentStatus())
                || snapshot.amountMinor() == 0)) {
            bookingReservationService.cancelHostFreeBooking(bookingId, hostId, reason);
            return new EventCancellationAction(
                    snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.FREE_BOOKING_CANCELLED
            );
        }

        if ("PENDING".equalsIgnoreCase(snapshot.refundStatus())
                && snapshot.refundId() != null
                && !snapshot.refundId().isBlank()) {
            return new EventCancellationAction(
                    snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.REFUND_ALREADY_PENDING
            );
        }

        if (List.of("CONFIRMED", "CANCELLED", "PAID_REQUIRES_REVIEW")
                .contains(snapshot.bookingStatus())) {
            createRefund(snapshot, normalizedReason(reason, "Event cancellation"));
            return new EventCancellationAction(
                    snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.REFUND_SUBMITTED
            );
        }

        return new EventCancellationAction(
                snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.ALREADY_SETTLED
        );
    }

    private EventCancellationAction cancelPendingCheckout(
            BookingReservationService.CancellationSnapshot snapshot,
            Long hostId,
            String reason
    ) {
        if (snapshot.checkoutSessionId() == null || snapshot.checkoutSessionId().isBlank()) {
            throw new PaymentProviderException(
                    "The pending checkout has no linked provider Session; inventory was retained for review."
            );
        }

        try {
            Session session = stripeGateway.retrieveCheckout(
                    snapshot.checkoutSessionId(), requestOptions(null)
            );
            if (isPaid(session)) {
                confirmPaidSession(session);
                BookingReservationService.CancellationSnapshot paidSnapshot =
                        bookingReservationService.getHostEventCancellation(snapshot.bookingId(), hostId);
                createRefund(paidSnapshot, normalizedReason(reason, "Event cancellation"));
                return new EventCancellationAction(
                        snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.REFUND_SUBMITTED
                );
            }

            if (!isExpired(session) && isOpen(session)) {
                session = stripeGateway.expireCheckout(
                        session,
                        requestOptions("eventhub-expire-" + snapshot.checkoutSessionId())
                );
            }

            if (isPaid(session)) {
                confirmPaidSession(session);
                BookingReservationService.CancellationSnapshot paidSnapshot =
                        bookingReservationService.getHostEventCancellation(snapshot.bookingId(), hostId);
                createRefund(paidSnapshot, normalizedReason(reason, "Event cancellation"));
                return new EventCancellationAction(
                        snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.REFUND_SUBMITTED
                );
            }

            if (!isExpired(session)) {
                throw new PaymentProviderException(
                        "The Checkout Session is still awaiting a final payment state; inventory was retained."
                );
            }

            bookingReservationService.expirePaymentForEventCancellation(
                    snapshot.checkoutSessionId(),
                    "CANCELLED",
                    normalizedReason(reason, "Event cancellation")
            );
            return new EventCancellationAction(
                    snapshot.bookingId(), snapshot.reference(), EventCancellationOutcome.PENDING_SESSION_EXPIRED
            );
        } catch (StripeException exception) {
            throw new PaymentProviderException(
                    "The Checkout Session could not be closed; inventory was retained for a safe retry.",
                    exception
            );
        }
    }

    private Booking createRefund(BookingReservationService.CancellationSnapshot snapshot, String reason) {
        if (snapshot.paymentIntentId() == null || snapshot.paymentIntentId().isBlank()) {
            throw new IllegalStateException("This payment is not ready for a refund");
        }
        if ("PENDING".equalsIgnoreCase(snapshot.refundStatus())
                && snapshot.refundId() != null
                && !snapshot.refundId().isBlank()) {
            throw new IllegalStateException("A refund is already processing for this booking");
        }

        try {
            RefundCreateParams params = RefundCreateParams.builder()
                    .setPaymentIntent(snapshot.paymentIntentId())
                    // Omitting amount requests the full remaining PaymentIntent amount.
                    .setReason(RefundCreateParams.Reason.REQUESTED_BY_CUSTOMER)
                    .putMetadata("booking_id", String.valueOf(snapshot.bookingId()))
                    .putMetadata("booking_reference", snapshot.reference())
                    .build();
            RequestOptions options = requestOptions(refundIdempotencyKey(snapshot));
            Refund refund = stripeGateway.createRefund(params, options);
            return bookingReservationService.recordRefund(
                    snapshot.bookingId(),
                    refund.getId(),
                    refund.getStatus(),
                    refund.getAmount(),
                    true,
                    reason
            );
        } catch (StripeException exception) {
            throw new PaymentProviderException(
                    "The refund could not be submitted. Please try again or contact support.",
                    exception
            );
        }
    }

    private SessionCreateParams buildCheckoutParams(Booking booking, Instant requestedExpiry) {
        if (!"AUD".equalsIgnoreCase(booking.getCurrency())) {
            throw new IllegalStateException("EventHub payments currently support AUD only");
        }

        SessionCreateParams.LineItem.PriceData.ProductData productData =
                SessionCreateParams.LineItem.PriceData.ProductData.builder()
                        .setName(booking.getEvent().getTitle())
                        .setDescription(buildDescription(booking))
                        .build();

        SessionCreateParams.LineItem.PriceData priceData =
                SessionCreateParams.LineItem.PriceData.builder()
                        .setCurrency(booking.getCurrency().toLowerCase(Locale.ROOT))
                        .setUnitAmount(toUnitAmount(booking))
                        .setProductData(productData)
                        .build();

        SessionCreateParams.PaymentIntentData paymentIntentData =
                SessionCreateParams.PaymentIntentData.builder()
                        .putMetadata("booking_id", String.valueOf(booking.getId()))
                        .putMetadata("booking_reference", booking.getReference())
                        .build();

        return SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSubmitType(SessionCreateParams.SubmitType.BOOK)
                .setCustomerEmail(booking.getUser().getEmail())
                .setClientReferenceId(booking.getReference())
                .setSuccessUrl(normalizedFrontendUrl() + "/booking-confirmation?session_id={CHECKOUT_SESSION_ID}")
                .setCancelUrl(normalizedFrontendUrl()
                        + "/event/" + booking.getEvent().getId()
                        + "?payment=cancelled&booking_id=" + booking.getId())
                .setExpiresAt(requestedExpiry.getEpochSecond())
                .putMetadata("booking_id", String.valueOf(booking.getId()))
                .putMetadata("booking_reference", booking.getReference())
                .setPaymentIntentData(paymentIntentData)
                .addLineItem(
                        SessionCreateParams.LineItem.builder()
                                .setQuantity(Long.valueOf(booking.getQuantity()))
                                .setPriceData(priceData)
                                .build()
                )
                .build();
    }

    private Booking confirmPaidSession(Session session) {
        return bookingReservationService.confirmPayment(
                session.getId(),
                session.getPaymentIntent(),
                session.getAmountTotal(),
                session.getCurrency()
        );
    }

    private long toUnitAmount(Booking booking) {
        if (booking.getQuantity() == null || booking.getQuantity() <= 0
                || booking.getPaymentAmountMinor() == null
                || booking.getPaymentAmountMinor() < 0) {
            throw new IllegalStateException("Booking amount is invalid");
        }
        if (booking.getPaymentAmountMinor() % booking.getQuantity() != 0) {
            throw new IllegalStateException("Booking total cannot be represented as an exact per-ticket amount");
        }
        return booking.getPaymentAmountMinor() / booking.getQuantity();
    }

    private String buildDescription(Booking booking) {
        String seats = booking.getSeatNumberList().isEmpty()
                ? booking.getQuantity() + " ticket(s)"
                : "Seats " + String.join(", ", booking.getSeatNumberList());
        String description = booking.getEvent().getDate() + " · " + seats;
        return description.length() > 500 ? description.substring(0, 500) : description;
    }

    private boolean isPaid(Session session) {
        return session != null && ("paid".equalsIgnoreCase(session.getPaymentStatus())
                || "no_payment_required".equalsIgnoreCase(session.getPaymentStatus()));
    }

    private boolean isExpired(Session session) {
        return session != null && "expired".equalsIgnoreCase(session.getStatus());
    }

    private boolean isOpen(Session session) {
        return session != null && "open".equalsIgnoreCase(session.getStatus());
    }

    private LocalDateTime providerExpiry(Session session) {
        if (session == null || session.getExpiresAt() == null) {
            throw new IllegalStateException("Stripe did not return the Checkout Session expiry");
        }
        return LocalDateTime.ofInstant(
                Instant.ofEpochSecond(session.getExpiresAt()),
                ZoneOffset.UTC
        );
    }

    private int validCheckoutExpirationMinutes() {
        if (checkoutExpirationMinutes < MINIMUM_CHECKOUT_EXPIRY_MINUTES
                || checkoutExpirationMinutes > MAXIMUM_CHECKOUT_EXPIRY_MINUTES) {
            throw new IllegalStateException(
                    "Stripe checkout expiration must be between 31 minutes and 24 hours"
            );
        }
        return checkoutExpirationMinutes;
    }

    private Instant requestedExpiry(Booking booking) {
        if (booking.getPaymentExpiresAt() == null) {
            throw new IllegalStateException("Booking is missing its deterministic Checkout Session expiry");
        }
        return booking.getPaymentExpiresAt().toInstant(ZoneOffset.UTC);
    }

    private RequestOptions requestOptions(String idempotencyKey) {
        if (stripeSecretKey == null || stripeSecretKey.isBlank()) {
            throw new IllegalStateException("Stripe is not configured");
        }
        RequestOptions.RequestOptionsBuilder builder = RequestOptions.builder()
                .setApiKey(stripeSecretKey.trim());
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            builder.setIdempotencyKey(idempotencyKey);
        }
        return builder.build();
    }

    private String refundIdempotencyKey(BookingReservationService.CancellationSnapshot snapshot) {
        String suffix = ("FAILED".equalsIgnoreCase(snapshot.refundStatus())
                || "PARTIALLY_REFUNDED".equalsIgnoreCase(snapshot.refundStatus()))
                && snapshot.refundId() != null
                && !snapshot.refundId().isBlank()
                ? "-retry-" + snapshot.refundId()
                : "-initial";
        return "eventhub-refund-" + snapshot.reference() + suffix;
    }

    private String normalizedReason(String reason, String fallback) {
        String normalized = reason == null || reason.isBlank() ? fallback : reason.trim();
        if (normalized.length() > 255) {
            throw new IllegalArgumentException("Cancellation reason must be 255 characters or fewer");
        }
        return normalized;
    }

    private String normalizedFrontendUrl() {
        return frontendUrl.endsWith("/") ? frontendUrl.substring(0, frontendUrl.length() - 1) : frontendUrl;
    }

    public record CheckoutResult(
            Long bookingId,
            String bookingReference,
            boolean requiresPayment,
            String checkoutSessionId,
            String checkoutUrl,
            String status,
            LocalDateTime checkoutExpiresAt
    ) {
        static CheckoutResult freeBooking(Booking booking) {
            return new CheckoutResult(
                    booking.getId(), booking.getReference(), false, null, null, booking.getStatus(), null
            );
        }

        static CheckoutResult paidBooking(Booking booking) {
            return new CheckoutResult(
                    booking.getId(),
                    booking.getReference(),
                    true,
                    booking.getStripeCheckoutSessionId(),
                    booking.getStripeCheckoutUrl(),
                    booking.getStatus(),
                    booking.getPaymentExpiresAt()
            );
        }

        static CheckoutResult completedBooking(Booking booking) {
            return new CheckoutResult(
                    booking.getId(),
                    booking.getReference(),
                    false,
                    booking.getStripeCheckoutSessionId(),
                    null,
                    booking.getStatus(),
                    null
            );
        }
    }

    public record CheckoutStatus(
            Long bookingId,
            String bookingReference,
            String bookingStatus,
            String paymentStatus
    ) {
        static CheckoutStatus from(Booking booking) {
            return new CheckoutStatus(
                    booking.getId(), booking.getReference(), booking.getStatus(), booking.getPaymentStatus()
            );
        }
    }

    public record ExpirySweepResult(
            int candidates,
            int paid,
            int expired,
            int deferred,
            int providerFailures
    ) {}

    public record EventCancellationAction(
            Long bookingId,
            String bookingReference,
            EventCancellationOutcome outcome
    ) {}

    public enum EventCancellationOutcome {
        PENDING_SESSION_EXPIRED,
        REFUND_SUBMITTED,
        REFUND_ALREADY_PENDING,
        FREE_BOOKING_CANCELLED,
        ALREADY_SETTLED
    }

    public static class PaymentProviderException extends RuntimeException {
        public PaymentProviderException(String message) {
            super(message);
        }

        public PaymentProviderException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
