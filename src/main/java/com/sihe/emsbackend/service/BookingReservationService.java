package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.StripeRefundRecord;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import com.sihe.emsbackend.repository.StripeRefundRecordRepository;
import com.sihe.emsbackend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Service
public class BookingReservationService {

    private static final String AUD = "AUD";
    private static final int MINIMUM_CHECKOUT_EXPIRY_MINUTES = 31;
    private static final int MAXIMUM_CHECKOUT_EXPIRY_MINUTES = 24 * 60;
    private static final long MINIMUM_PAID_CHECKOUT_AMOUNT_MINOR = 50;
    private static final long MAXIMUM_CHECKOUT_AMOUNT_MINOR = 99_999_999;

    private final BookingRepository bookingRepository;
    private final EventRepository eventRepository;
    private final UserRepository userRepository;
    private final SeatLayoutService seatLayoutService;
    private final StripeRefundRecordRepository stripeRefundRecordRepository;
    private TransactionTemplate transactionTemplate;

    @Value("${stripe.currency:aud}")
    private String configuredCurrency;

    @Value("${stripe.checkout-expiration-minutes:35}")
    private int checkoutExpirationMinutes;

    public BookingReservationService(
            BookingRepository bookingRepository,
            EventRepository eventRepository,
            UserRepository userRepository,
            SeatLayoutService seatLayoutService,
            StripeRefundRecordRepository stripeRefundRecordRepository
    ) {
        this.bookingRepository = bookingRepository;
        this.eventRepository = eventRepository;
        this.userRepository = userRepository;
        this.seatLayoutService = seatLayoutService;
        this.stripeRefundRecordRepository = stripeRefundRecordRepository;
    }

    @Autowired
    void configureTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Booking reserve(
            Long userId,
            Long eventId,
            Integer quantity,
            List<String> selectedSeats,
            String clientRequestId
    ) {
        String normalizedRequestId = normalizeRequestId(clientRequestId);
        if (selectedSeats == null
                || selectedSeats.isEmpty()
                || selectedSeats.stream().anyMatch(seat -> seat == null || seat.isBlank())) {
            throw new IllegalArgumentException("At least one valid seat selection is required");
        }
        String requestFingerprint = requestFingerprint(eventId, quantity, selectedSeats);
        Booking existing = bookingRepository.findByUserIdAndClientRequestId(userId, normalizedRequestId)
                .orElse(null);
        if (existing != null) {
            return requireMatchingRequest(existing, requestFingerprint);
        }

        try {
            if (transactionTemplate == null) {
                // Unit tests can exercise the transaction body without a Spring context.
                return createReservation(
                        userId, eventId, quantity, selectedSeats, normalizedRequestId, requestFingerprint
                );
            }
            return Objects.requireNonNull(transactionTemplate.execute(status -> createReservation(
                    userId, eventId, quantity, selectedSeats, normalizedRequestId, requestFingerprint
            )));
        } catch (DataIntegrityViolationException exception) {
            // A concurrent request can win the unique (user, idempotency key) insert.
            // The failed insert ran in its own transaction, so this read is safe.
            Booking winner = transactionTemplate == null
                    ? bookingRepository.findByUserIdAndClientRequestId(userId, normalizedRequestId)
                            .orElseThrow(() -> exception)
                    : transactionTemplate.execute(status ->
                            bookingRepository.findByUserIdAndClientRequestId(userId, normalizedRequestId)
                                    .orElseThrow(() -> exception)
                    );
            return requireMatchingRequest(winner, requestFingerprint);
        }
    }

    @Transactional
    protected Booking createReservation(
            Long userId,
            Long eventId,
            Integer quantity,
            List<String> selectedSeats,
            String normalizedRequestId,
            String requestFingerprint
    ) {
        Booking existing = bookingRepository.findByUserIdAndClientRequestId(userId, normalizedRequestId)
                .orElse(null);
        if (existing != null) {
            return requireMatchingRequest(existing, requestFingerprint);
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User account not found"));
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event not found"));

        validateBookable(event, quantity);
        List<String> assignedSeats = seatLayoutService.assignRequestedSeats(event, quantity, selectedSeats);

        long unitAmountMinor;
        long amountMinor;
        try {
            unitAmountMinor = toMinorUnits(event.getTicketPrice());
            amountMinor = Math.multiplyExact(unitAmountMinor, assignedSeats.size());
        } catch (ArithmeticException exception) {
            throw new IllegalStateException("The booking amount is outside the supported AUD range", exception);
        }
        if ((amountMinor > 0 && amountMinor < MINIMUM_PAID_CHECKOUT_AMOUNT_MINOR)
                || amountMinor > MAXIMUM_CHECKOUT_AMOUNT_MINOR) {
            throw new IllegalStateException("The booking total is outside the supported AUD payment range");
        }
        String currency = configuredCurrency();
        LocalDateTime paymentExpiry = amountMinor == 0
                ? null
                : utcNow().plusMinutes(validCheckoutExpirationMinutes());

        event.setTicketQuantity(event.getTicketQuantity() - assignedSeats.size());
        eventRepository.save(event);

        Booking booking = new Booking();
        booking.setEvent(event);
        booking.setUser(user);
        booking.setQuantity(assignedSeats.size());
        booking.setSeatNumbers(String.join(",", assignedSeats));
        booking.setUnitPrice(toMajorUnits(unitAmountMinor));
        booking.setTotalPrice(toMajorUnits(amountMinor));
        booking.setPaymentAmountMinor(amountMinor);
        booking.setCurrency(currency);
        booking.setClientRequestId(normalizedRequestId);
        booking.setInventoryReleased(false);

        if (amountMinor == 0) {
            booking.setStatus("CONFIRMED");
            booking.setPaymentStatus("NO_PAYMENT_REQUIRED");
        } else {
            booking.setStatus("PENDING_PAYMENT");
            booking.setPaymentStatus("PENDING");
            booking.setPaymentExpiresAt(paymentExpiry);
        }

        return bookingRepository.saveAndFlush(booking);
    }

    @Transactional
    public Booking attachCheckout(
            Long bookingId,
            String sessionId,
            String checkoutUrl,
            LocalDateTime providerExpiresAt
    ) {
        Booking booking = requireLockedBooking(bookingId);
        if (!"PENDING_PAYMENT".equals(booking.getStatus())) {
            return booking;
        }
        if (sessionId == null || sessionId.isBlank()
                || checkoutUrl == null || checkoutUrl.isBlank()
                || providerExpiresAt == null) {
            throw new IllegalArgumentException("Stripe returned an incomplete Checkout Session");
        }
        if (booking.getStripeCheckoutSessionId() != null
                && !booking.getStripeCheckoutSessionId().equals(sessionId)) {
            throw new IllegalStateException("A different Checkout Session is already attached to this booking");
        }
        booking.setStripeCheckoutSessionId(sessionId);
        booking.setStripeCheckoutUrl(checkoutUrl);
        booking.setPaymentExpiresAt(providerExpiresAt);
        return bookingRepository.save(booking);
    }

    @Transactional
    public void markCheckoutCreationFailed(Long bookingId) {
        Booking booking = requireLockedBooking(bookingId);
        if ("PENDING_PAYMENT".equals(booking.getStatus()) && booking.getStripeCheckoutSessionId() == null) {
            releaseInventory(booking);
            booking.setStatus("PAYMENT_FAILED");
            booking.setPaymentStatus("FAILED");
            bookingRepository.save(booking);
        }
    }

    /**
     * Releases an ambiguous, unlinked provider hold only after its absolute
     * Checkout expiry plus a conservative safety window. A concurrent retry
     * that attached a Session wins under the booking row lock and prevents the
     * release.
     */
    @Transactional
    public boolean expireUnlinkedCheckoutAfterSafetyWindow(Long bookingId) {
        Booking booking = requireLockedBooking(bookingId);
        LocalDateTime safeReleaseAt = booking.getPaymentExpiresAt() == null
                ? null
                : booking.getPaymentExpiresAt().plusHours(1);
        if (!"PENDING_PAYMENT".equals(booking.getStatus())
                || booking.getStripeCheckoutSessionId() != null
                || safeReleaseAt == null
                || safeReleaseAt.isAfter(utcNow())) {
            return false;
        }

        releaseInventory(booking);
        booking.setStatus("PAYMENT_EXPIRED");
        booking.setPaymentStatus("EXPIRED");
        booking.setPaymentExpiresAt(null);
        booking.setNotificationMessage("Checkout expired before it could be recovered. Please start again.");
        bookingRepository.save(booking);
        return true;
    }

    @Transactional
    public Booking confirmPayment(
            String sessionId,
            String paymentIntentId,
            Long paidAmountMinor,
            String paidCurrency
    ) {
        Booking booking = bookingRepository.findByStripeCheckoutSessionIdForUpdate(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Checkout session is not linked to a booking"));

        if ("CONFIRMED".equals(booking.getStatus()) && "PAID".equals(booking.getPaymentStatus())) {
            return booking;
        }
        if (isPaidReview(booking)) {
            if ((booking.getStripePaymentIntentId() == null || booking.getStripePaymentIntentId().isBlank())
                    && paymentIntentId != null && !paymentIntentId.isBlank()) {
                booking.setStripePaymentIntentId(paymentIntentId);
            }
            booking.setPaymentExpiresAt(null);
            return bookingRepository.save(booking);
        }

        // A delayed or replayed Checkout event must never resurrect a cancelled
        // or refunded booking. A payment reported after a failed/expired hold is
        // financially real, but cannot safely reclaim its original assigned seats;
        // route it to refund review instead.
        if (!"PENDING_PAYMENT".equals(booking.getStatus())) {
            if ((booking.getStripePaymentIntentId() == null || booking.getStripePaymentIntentId().isBlank())
                    && paymentIntentId != null && !paymentIntentId.isBlank()) {
                booking.setStripePaymentIntentId(paymentIntentId);
            }
            if ("PAYMENT_EXPIRED".equals(booking.getStatus())
                    || "PAYMENT_FAILED".equals(booking.getStatus())) {
                return markPaidForReview(
                        booking,
                        "Payment was received after the booking hold ended and requires a refund review."
                );
            }
            return bookingRepository.save(booking);
        }

        // Persist the provider payment identifier in every paid outcome,
        // including paths that require human review and refunding.
        booking.setStripePaymentIntentId(paymentIntentId);

        if (paymentIntentId == null || paymentIntentId.isBlank()
                || paidAmountMinor == null
                || !paidAmountMinor.equals(booking.getPaymentAmountMinor())
                || paidCurrency == null
                || !AUD.equalsIgnoreCase(paidCurrency)
                || !paidCurrency.equalsIgnoreCase(booking.getCurrency())) {
            return markPaidForReview(
                    booking,
                    "Payment was received, but its amount, currency, or provider reference requires manual review."
            );
        }

        Event event = eventRepository.findByIdForUpdate(booking.getEvent().getId()).orElse(null);
        if (event == null) {
            return markPaidForReview(
                    booking,
                    "Payment was received, but the linked event is unavailable and requires a refund review."
            );
        }
        if (!isBookableForConfirmation(event)) {
            return markPaidForReview(
                    booking,
                    "Payment was received after the event stopped accepting bookings and requires a refund review."
            );
        }

        if (booking.isInventoryReleased()) {
            return markPaidForReview(
                    booking,
                    "Payment was received after the assigned-seat hold was released and requires a refund review."
            );
        }

        booking.setStatus("CONFIRMED");
        booking.setPaymentStatus("PAID");
        booking.setPaymentExpiresAt(null);
        booking.setNotificationMessage("Payment confirmed. Your booking is ready.");
        return bookingRepository.save(booking);
    }

    @Transactional
    public Booking expirePayment(String sessionId, String paymentStatus) {
        return expirePayment(sessionId, paymentStatus, null);
    }

    @Transactional
    public Booking expirePaymentForEventCancellation(
            String sessionId,
            String paymentStatus,
            String cancellationReason
    ) {
        return expirePayment(sessionId, paymentStatus, cancellationReason);
    }

    private Booking expirePayment(
            String sessionId,
            String paymentStatus,
            String cancellationReason
    ) {
        Booking booking = bookingRepository.findByStripeCheckoutSessionIdForUpdate(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Checkout session is not linked to a booking"));
        if (!"PENDING_PAYMENT".equals(booking.getStatus())) {
            return booking;
        }

        releaseInventory(booking);
        booking.setStatus("PAYMENT_EXPIRED");
        booking.setPaymentStatus(paymentStatus);
        booking.setPaymentExpiresAt(null);
        if (cancellationReason != null && !cancellationReason.isBlank()) {
            booking.setCancellationReason(cancellationReason);
            booking.setCancelledAt(utcNow());
        }
        return bookingRepository.save(booking);
    }

    @Transactional(readOnly = true)
    public Booking getOwnedCheckout(String sessionId, Long userId) {
        Booking booking = bookingRepository.findByStripeCheckoutSessionId(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Checkout session not found"));
        if (!booking.getUser().getId().equals(userId)) {
            throw new SecurityException("You cannot access this checkout session");
        }
        return booking;
    }

    @Transactional(readOnly = true)
    public Booking getOwnedBookingCheckout(Long bookingId, Long userId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (!booking.getUser().getId().equals(userId)) {
            throw new SecurityException("You cannot access this booking checkout");
        }
        return booking;
    }

    @Transactional(readOnly = true)
    public CancellationSnapshot getUserCancellation(Long bookingId, Long userId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (!booking.getUser().getId().equals(userId)) {
            throw new SecurityException("You cannot cancel this booking");
        }
        validateCancellable(booking);
        return toCancellationSnapshot(booking);
    }

    @Transactional(readOnly = true)
    public CancellationSnapshot getHostRefund(Long bookingId, Long hostId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (booking.getEvent().getHost() == null || !booking.getEvent().getHost().getId().equals(hostId)) {
            throw new SecurityException("You cannot refund this booking");
        }
        if (!List.of("CONFIRMED", "CANCELLED", "PAID_REQUIRES_REVIEW").contains(booking.getStatus())) {
            throw new IllegalStateException("This booking cannot be refunded in its current state");
        }
        return toCancellationSnapshot(booking);
    }

    @Transactional(readOnly = true)
    public CancellationSnapshot getHostEventCancellation(Long bookingId, Long hostId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (booking.getEvent().getHost() == null
                || !booking.getEvent().getHost().getId().equals(hostId)) {
            throw new SecurityException("You cannot cancel this booking");
        }
        return toCancellationSnapshot(booking);
    }

    @Transactional
    public Booking recordRefund(
            Long bookingId,
            String refundId,
            String gatewayStatus,
            Long refundedAmountMinor,
            boolean fullRefundKnown,
            String reason
    ) {
        Booking booking = requireLockedBooking(bookingId);
        StripeRefundRecord currentRefund = recordProviderRefund(
                booking, refundId, gatewayStatus, refundedAmountMinor
        );
        releaseInventory(booking);
        if (refundId != null && !refundId.isBlank()) {
            booking.setStripeRefundId(refundId);
        }
        booking.setCancelledAt(booking.getCancelledAt() == null ? utcNow() : booking.getCancelledAt());
        if (reason != null && !reason.isBlank()) {
            booking.setCancellationReason(reason);
        }

        List<StripeRefundRecord> refundLedger = stripeRefundRecordRepository.findByBookingId(bookingId);
        long succeededAmountMinor = refundLedger.stream()
                .filter(refund -> "succeeded".equalsIgnoreCase(refund.getStatus()))
                .map(StripeRefundRecord::getAmountMinor)
                .filter(Objects::nonNull)
                .reduce(0L, Math::addExact);
        booking.setRefundAmount(toMajorUnits(succeededAmountMinor));

        boolean currentRefundSucceeded = "succeeded".equalsIgnoreCase(currentRefund.getStatus());
        boolean fullRefund = currentRefundSucceeded
                && (fullRefundKnown
                    || booking.getPaymentAmountMinor() == null
                    || succeededAmountMinor >= booking.getPaymentAmountMinor());
        boolean hasPendingRefund = refundLedger.stream()
                .anyMatch(refund -> isPendingRefundStatus(refund.getStatus()));

        if (fullRefund || "REFUNDED".equalsIgnoreCase(booking.getRefundStatus())) {
            booking.setStatus("REFUNDED");
            booking.setRefundStatus("REFUNDED");
            booking.setPaymentStatus("REFUNDED");
            booking.setRefundedAt(booking.getRefundedAt() == null ? utcNow() : booking.getRefundedAt());
            booking.setNotificationMessage("Your booking was cancelled and the payment was refunded.");
        } else if (succeededAmountMinor > 0) {
            booking.setStatus("CANCELLED");
            booking.setRefundStatus("PARTIALLY_REFUNDED");
            booking.setPaymentStatus("PARTIALLY_REFUNDED");
            booking.setNotificationMessage("Your booking was cancelled and a partial refund was issued.");
        } else if (hasPendingRefund) {
            booking.setStatus("CANCELLED");
            booking.setRefundStatus("PENDING");
            booking.setNotificationMessage("Your booking was cancelled and the refund is processing.");
        } else {
            booking.setStatus("CANCELLED");
            booking.setRefundStatus("FAILED");
            booking.setNotificationMessage("Your booking was cancelled, but the refund needs manual review.");
        }
        return bookingRepository.save(booking);
    }

    private StripeRefundRecord recordProviderRefund(
            Booking booking,
            String refundId,
            String gatewayStatus,
            Long refundedAmountMinor
    ) {
        if (refundId == null || refundId.isBlank()) {
            throw new IllegalArgumentException("Stripe refund is missing its provider id");
        }
        if (refundedAmountMinor == null || refundedAmountMinor < 0) {
            throw new IllegalArgumentException("Stripe refund is missing a valid amount");
        }

        StripeRefundRecord refund = stripeRefundRecordRepository.findById(refundId)
                .orElseGet(StripeRefundRecord::new);
        if (refund.getBooking() != null && !booking.getId().equals(refund.getBooking().getId())) {
            throw new IllegalStateException("Stripe refund is already linked to a different booking");
        }

        refund.setRefundId(refundId);
        refund.setBooking(booking);
        refund.setAmountMinor(refundedAmountMinor);
        refund.setStatus(monotonicRefundStatus(refund.getStatus(), gatewayStatus));
        return stripeRefundRecordRepository.saveAndFlush(refund);
    }

    private String monotonicRefundStatus(String existingStatus, String incomingStatus) {
        String normalizedIncoming = incomingStatus == null || incomingStatus.isBlank()
                ? "pending"
                : incomingStatus.trim().toLowerCase(Locale.ROOT);
        if (existingStatus == null || existingStatus.isBlank()) {
            return normalizedIncoming;
        }
        String normalizedExisting = existingStatus.trim().toLowerCase(Locale.ROOT);
        return refundStatusRank(normalizedIncoming) > refundStatusRank(normalizedExisting)
                ? normalizedIncoming
                : normalizedExisting;
    }

    private int refundStatusRank(String status) {
        return switch (status) {
            case "succeeded" -> 3;
            case "failed", "canceled" -> 2;
            default -> 1;
        };
    }

    private boolean isPendingRefundStatus(String status) {
        return status != null
                && !"succeeded".equalsIgnoreCase(status)
                && !"failed".equalsIgnoreCase(status)
                && !"canceled".equalsIgnoreCase(status);
    }

    @Transactional
    public Booking cancelHostFreeBooking(Long bookingId, Long hostId, String reason) {
        Booking booking = requireLockedBooking(bookingId);
        if (booking.getEvent().getHost() == null
                || !booking.getEvent().getHost().getId().equals(hostId)) {
            throw new SecurityException("You cannot cancel this booking");
        }
        if (!"CONFIRMED".equals(booking.getStatus())
                || !"NO_PAYMENT_REQUIRED".equals(booking.getPaymentStatus())) {
            throw new IllegalStateException("This free booking cannot be cancelled in its current state");
        }
        releaseInventory(booking);
        booking.setStatus("CANCELLED");
        booking.setRefundStatus("NOT_REQUIRED");
        booking.setCancellationReason(reason);
        booking.setCancelledAt(utcNow());
        booking.setNotificationMessage("Your booking was cancelled.");
        return bookingRepository.save(booking);
    }

    @Transactional
    public Booking cancelFreeBooking(Long bookingId, Long userId, String reason) {
        Booking booking = requireLockedBooking(bookingId);
        if (!booking.getUser().getId().equals(userId)) {
            throw new SecurityException("You cannot cancel this booking");
        }
        validateCancellable(booking);
        releaseInventory(booking);
        booking.setStatus("CANCELLED");
        booking.setPaymentStatus("NO_PAYMENT_REQUIRED");
        booking.setRefundStatus("NOT_REQUIRED");
        booking.setCancellationReason(reason);
        booking.setCancelledAt(utcNow());
        booking.setNotificationMessage("Your booking was cancelled.");
        return bookingRepository.save(booking);
    }

    @Transactional(readOnly = true)
    public List<ExpiredCheckoutCandidate> findExpiredCheckoutCandidates() {
        return bookingRepository.findByStatusAndPaymentExpiresAtBefore(
                        "PENDING_PAYMENT",
                        utcNow()
                ).stream()
                .map(booking -> new ExpiredCheckoutCandidate(
                        booking.getId(), booking.getStripeCheckoutSessionId(), booking.getReference()
                ))
                .toList();
    }

    private void validateBookable(Event event, Integer quantity) {
        if (!"APPROVED".equalsIgnoreCase(event.getApprovalStatus())
                || !"ACTIVE".equalsIgnoreCase(event.getStatus())) {
            throw new IllegalStateException("This event is not available for booking");
        }
        if (event.getDate() == null || event.getDate().isBefore(LocalDate.now())) {
            throw new IllegalStateException("This event is no longer available for booking");
        }
        if (quantity == null || quantity <= 0 || quantity > 20) {
            throw new IllegalArgumentException("Ticket quantity must be between 1 and 20");
        }
        if (event.getTicketQuantity() == null || event.getTicketQuantity() < quantity) {
            throw new IllegalStateException("There are not enough tickets remaining");
        }
        if (event.getTicketPrice() == null
                || !Double.isFinite(event.getTicketPrice())
                || event.getTicketPrice() < 0) {
            throw new IllegalStateException("This event does not have a valid ticket price");
        }
    }

    private void validateCancellable(Booking booking) {
        if (!"CONFIRMED".equals(booking.getStatus())) {
            throw new IllegalStateException("Only confirmed bookings can be cancelled");
        }
        if (booking.getEvent().getDate() == null || !booking.getEvent().getDate().isAfter(LocalDate.now())) {
            throw new IllegalStateException("Bookings cannot be cancelled on or after the event date");
        }
    }

    private CancellationSnapshot toCancellationSnapshot(Booking booking) {
        return new CancellationSnapshot(
                booking.getId(),
                booking.getReference(),
                booking.getStripePaymentIntentId(),
                booking.getPaymentAmountMinor(),
                booking.getCurrency(),
                booking.getPaymentStatus(),
                booking.getStatus(),
                booking.getRefundStatus(),
                booking.getStripeCheckoutSessionId(),
                booking.getStripeRefundId()
        );
    }

    private Booking markPaidForReview(Booking booking, String message) {
        booking.setStatus("PAID_REQUIRES_REVIEW");
        booking.setPaymentStatus("PAID_REQUIRES_REVIEW");
        booking.setPaymentExpiresAt(null);
        booking.setNotificationMessage(message);
        return bookingRepository.save(booking);
    }

    private boolean isPaidReview(Booking booking) {
        return "PAID_REQUIRES_REVIEW".equalsIgnoreCase(booking.getStatus())
                || "PAID_REQUIRES_REVIEW".equalsIgnoreCase(booking.getPaymentStatus());
    }

    private boolean isBookableForConfirmation(Event event) {
        return "APPROVED".equalsIgnoreCase(event.getApprovalStatus())
                && "ACTIVE".equalsIgnoreCase(event.getStatus())
                && event.getDate() != null
                && !event.getDate().isBefore(LocalDate.now());
    }

    private void releaseInventory(Booking booking) {
        if (booking.isInventoryReleased()) {
            return;
        }
        Event event = eventRepository.findByIdForUpdate(booking.getEvent().getId())
                .orElseThrow(() -> new IllegalStateException("Event not found while releasing inventory"));
        event.setTicketQuantity((event.getTicketQuantity() == null ? 0 : event.getTicketQuantity()) + booking.getQuantity());
        eventRepository.save(event);
        booking.setInventoryReleased(true);
    }

    private Booking requireLockedBooking(Long bookingId) {
        return bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found"));
    }

    private long toMinorUnits(Double amount) {
        if (amount == null) {
            return 0;
        }
        return BigDecimal.valueOf(amount)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    private double toMajorUnits(long amountMinor) {
        return BigDecimal.valueOf(amountMinor, 2).doubleValue();
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private String configuredCurrency() {
        String currency = configuredCurrency == null
                ? ""
                : configuredCurrency.trim().toUpperCase(Locale.ROOT);
        if (!AUD.equals(currency)) {
            throw new IllegalStateException("EventHub payments currently support AUD only");
        }
        return currency;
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

    private Booking requireMatchingRequest(Booking booking, String requestFingerprint) {
        String existingFingerprint = requestFingerprint(
                booking.getEvent().getId(),
                booking.getQuantity(),
                booking.getSeatNumberList()
        );
        if (!existingFingerprint.equals(requestFingerprint)) {
            throw new IdempotencyConflictException(
                    "This Idempotency-Key was already used for a different checkout request"
            );
        }
        return booking;
    }

    private String requestFingerprint(Long eventId, Integer quantity, List<String> selectedSeats) {
        String normalizedSeats = selectedSeats == null
                ? ""
                : selectedSeats.stream()
                        .map(value -> value == null ? "" : value.trim())
                        .sorted(Comparator.naturalOrder())
                        .reduce((left, right) -> left + "\u001f" + right)
                        .orElse("");
        String canonical = String.valueOf(eventId) + "\u001e"
                + String.valueOf(quantity) + "\u001e"
                + normalizedSeats;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private String normalizeRequestId(String clientRequestId) {
        if (clientRequestId == null || !clientRequestId.matches("[A-Za-z0-9_-]{8,80}")) {
            throw new IllegalArgumentException("A valid Idempotency-Key header is required");
        }
        return clientRequestId;
    }

    public record CancellationSnapshot(
            Long bookingId,
            String reference,
            String paymentIntentId,
            Long amountMinor,
            String currency,
            String paymentStatus,
            String bookingStatus,
            String refundStatus,
            String checkoutSessionId,
            String refundId
    ) {}

    public record ExpiredCheckoutCandidate(Long bookingId, String checkoutSessionId, String reference) {}

    public static class IdempotencyConflictException extends IllegalStateException {
        public IdempotencyConflictException(String message) {
            super(message);
        }
    }
}
