package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.model.StripeRefundRecord;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import com.sihe.emsbackend.repository.StripeRefundRecordRepository;
import com.sihe.emsbackend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookingReservationServiceTests {

    @Mock BookingRepository bookingRepository;
    @Mock EventRepository eventRepository;
    @Mock UserRepository userRepository;
    @Mock SeatLayoutService seatLayoutService;
    @Mock StripeRefundRecordRepository stripeRefundRecordRepository;

    private BookingReservationService service;

    @BeforeEach
    void setUp() {
        service = new BookingReservationService(
                bookingRepository,
                eventRepository,
                userRepository,
                seatLayoutService,
                stripeRefundRecordRepository
        );
        Map<String, StripeRefundRecord> refundLedger = new HashMap<>();
        lenient().when(stripeRefundRecordRepository.findById(anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(refundLedger.get(invocation.getArgument(0))));
        lenient().when(stripeRefundRecordRepository.saveAndFlush(any(StripeRefundRecord.class)))
                .thenAnswer(invocation -> {
                    StripeRefundRecord refund = invocation.getArgument(0);
                    refundLedger.put(refund.getRefundId(), refund);
                    return refund;
                });
        lenient().when(stripeRefundRecordRepository.findByBookingId(anyLong()))
                .thenAnswer(invocation -> refundLedger.values().stream()
                        .filter(refund -> refund.getBooking() != null
                                && invocation.<Long>getArgument(0).equals(refund.getBooking().getId()))
                        .toList());
        ReflectionTestUtils.setField(service, "configuredCurrency", "aud");
        ReflectionTestUtils.setField(service, "checkoutExpirationMinutes", 35);
    }

    @Test
    void reservesInventoryAndCalculatesAmountOnTheServer() {
        User user = new User();
        user.setId(7L);
        user.setEmail("customer@example.com");

        Event event = bookableEvent();
        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.empty());
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        when(seatLayoutService.assignRequestedSeats(event, 2, List.of("A1", "A2")))
                .thenReturn(List.of("A1", "A2"));
        when(bookingRepository.saveAndFlush(any(Booking.class))).thenAnswer(invocation -> {
            Booking booking = invocation.getArgument(0);
            booking.setId(99L);
            booking.onCreate();
            return booking;
        });

        Booking result = service.reserve(
                7L,
                10L,
                2,
                List.of("A1", "A2"),
                "request_12345678"
        );

        assertThat(event.getTicketQuantity()).isEqualTo(8);
        assertThat(result.getStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(result.getPaymentStatus()).isEqualTo("PENDING");
        assertThat(result.getPaymentAmountMinor()).isEqualTo(5000L);
        assertThat(result.getTotalPrice()).isEqualTo(50.0);
        assertThat(result.getSeatNumberList()).containsExactly("A1", "A2");
        assertThat(result.getCurrency()).isEqualTo("AUD");
        verify(eventRepository).save(event);
    }

    @Test
    void confirmsFreeBookingsWithoutCallingStripe() {
        User user = new User();
        user.setId(7L);
        Event event = bookableEvent();
        event.setTicketPrice(0.0);

        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.empty());
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        when(seatLayoutService.assignRequestedSeats(event, 1, List.of("A1")))
                .thenReturn(List.of("A1"));
        when(bookingRepository.saveAndFlush(any(Booking.class))).thenAnswer(invocation -> {
            Booking booking = invocation.getArgument(0);
            booking.onCreate();
            return booking;
        });

        Booking result = service.reserve(7L, 10L, 1, List.of("A1"), "request_12345678");

        assertThat(result.getStatus()).isEqualTo("CONFIRMED");
        assertThat(result.getPaymentStatus()).isEqualTo("NO_PAYMENT_REQUIRED");
        assertThat(result.getPaymentExpiresAt()).isNull();
    }

    @Test
    void derivesDisplayTotalsFromAuthoritativeAudMinorUnits() {
        User user = new User();
        user.setId(7L);
        Event event = bookableEvent();
        event.setTicketPrice(25.005);
        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.empty());
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        when(seatLayoutService.assignRequestedSeats(event, 2, List.of("A1", "A2")))
                .thenReturn(List.of("A1", "A2"));
        when(bookingRepository.saveAndFlush(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Booking result = service.reserve(
                7L, 10L, 2, List.of("A1", "A2"), "request_12345678"
        );

        assertThat(result.getPaymentAmountMinor()).isEqualTo(5_002L);
        assertThat(result.getUnitPrice()).isEqualTo(25.01);
        assertThat(result.getTotalPrice()).isEqualTo(50.02);
    }

    @Test
    void rejectsEventsThatAreNotApproved() {
        User user = new User();
        user.setId(7L);
        Event event = bookableEvent();
        event.setApprovalStatus("PENDING");

        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.empty());
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));

        assertThatThrownBy(() -> service.reserve(
                7L, 10L, 1, List.of("A1"), "request_12345678"
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not available");

        verify(bookingRepository, never()).saveAndFlush(any());
        verify(eventRepository, never()).save(any());
    }

    @Test
    void returnsExistingBookingOnlyWhenIdempotencyFingerprintMatches() {
        Booking existing = pendingBooking();
        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.of(existing));

        Booking result = service.reserve(
                7L, 10L, 2, List.of("A2", "A1"), "request_12345678"
        );

        assertThat(result).isSameAs(existing);
        verifyNoInteractions(userRepository, seatLayoutService);
        verify(eventRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void rejectsIdempotencyKeyReusedForDifferentRequest() {
        Booking existing = pendingBooking();
        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.reserve(
                7L, 10L, 2, List.of("A1", "A3"), "request_12345678"
        )).isInstanceOf(BookingReservationService.IdempotencyConflictException.class)
                .hasMessageContaining("different checkout request");
    }

    @Test
    void checkoutResumeLookupEnforcesBookingOwnership() {
        Booking existing = pendingBooking();
        when(bookingRepository.findById(88L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.getOwnedBookingCheckout(88L, 999L))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("cannot access");
    }

    @Test
    void concurrentIdempotencyInsertReturnsCommittedWinner() {
        User user = new User();
        user.setId(7L);
        Event event = bookableEvent();
        Booking winner = pendingBooking();
        when(bookingRepository.findByUserIdAndClientRequestId(7L, "request_12345678"))
                .thenReturn(Optional.empty(), Optional.empty(), Optional.of(winner));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        when(seatLayoutService.assignRequestedSeats(event, 2, List.of("A1", "A2")))
                .thenReturn(List.of("A1", "A2"));
        when(bookingRepository.saveAndFlush(any(Booking.class)))
                .thenThrow(new DataIntegrityViolationException("unique request key"));

        Booking result = service.reserve(
                7L, 10L, 2, List.of("A1", "A2"), "request_12345678"
        );

        assertThat(result).isSameAs(winner);
    }

    @Test
    void paidAmountMismatchBecomesTerminalReviewAndKeepsFirstPaymentIntent() {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_123");
        booking.setPaymentExpiresAt(LocalDateTime.now().plusMinutes(5));
        when(bookingRepository.findByStripeCheckoutSessionIdForUpdate("cs_123"))
                .thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Booking reviewed = service.confirmPayment("cs_123", "pi_first", 4999L, "aud");
        Booking repeated = service.confirmPayment("cs_123", "pi_second", 5000L, "aud");

        assertThat(reviewed.getStatus()).isEqualTo("PAID_REQUIRES_REVIEW");
        assertThat(reviewed.getPaymentStatus()).isEqualTo("PAID_REQUIRES_REVIEW");
        assertThat(reviewed.getStripePaymentIntentId()).isEqualTo("pi_first");
        assertThat(reviewed.getPaymentExpiresAt()).isNull();
        assertThat(repeated.getStripePaymentIntentId()).isEqualTo("pi_first");
        verify(eventRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void paymentForCancelledEventRequiresReviewInsteadOfConfirmation() {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_123");
        booking.getEvent().setStatus("CANCELLED");
        when(bookingRepository.findByStripeCheckoutSessionIdForUpdate("cs_123"))
                .thenReturn(Optional.of(booking));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(booking.getEvent()));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Booking result = service.confirmPayment("cs_123", "pi_123", 5000L, "aud");

        assertThat(result.getStatus()).isEqualTo("PAID_REQUIRES_REVIEW");
        assertThat(result.getStripePaymentIntentId()).isEqualTo("pi_123");
        assertThat(result.getPaymentExpiresAt()).isNull();
    }

    @Test
    void latePaymentWithoutRestorableInventoryRequiresReview() {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_123");
        booking.setInventoryReleased(true);
        booking.getEvent().setTicketQuantity(1);
        when(bookingRepository.findByStripeCheckoutSessionIdForUpdate("cs_123"))
                .thenReturn(Optional.of(booking));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(booking.getEvent()));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Booking result = service.confirmPayment("cs_123", "pi_123", 5000L, "aud");

        assertThat(result.getStatus()).isEqualTo("PAID_REQUIRES_REVIEW");
        assertThat(result.getStripePaymentIntentId()).isEqualTo("pi_123");
        assertThat(result.getPaymentExpiresAt()).isNull();
        assertThat(result.isInventoryReleased()).isTrue();
    }

    @Test
    void latePaymentNeverReclaimsReleasedAssignedSeatsEvenWhenCapacityExists() {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_123");
        booking.setInventoryReleased(true);
        booking.getEvent().setTicketQuantity(20);
        when(bookingRepository.findByStripeCheckoutSessionIdForUpdate("cs_123"))
                .thenReturn(Optional.of(booking));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(booking.getEvent()));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Booking result = service.confirmPayment("cs_123", "pi_123", 5000L, "aud");

        assertThat(result.getStatus()).isEqualTo("PAID_REQUIRES_REVIEW");
        assertThat(result.isInventoryReleased()).isTrue();
        assertThat(booking.getEvent().getTicketQuantity()).isEqualTo(20);
        verify(eventRepository, never()).save(any());
    }

    @Test
    void delayedCheckoutEventCannotResurrectARefundedBooking() {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_123");
        booking.setStripePaymentIntentId("pi_123");
        booking.setStatus("REFUNDED");
        booking.setPaymentStatus("REFUNDED");
        booking.setRefundStatus("REFUNDED");
        booking.setInventoryReleased(true);
        when(bookingRepository.findByStripeCheckoutSessionIdForUpdate("cs_123"))
                .thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Booking result = service.confirmPayment("cs_123", "pi_123", 5000L, "aud");

        assertThat(result.getStatus()).isEqualTo("REFUNDED");
        assertThat(result.getPaymentStatus()).isEqualTo("REFUNDED");
        assertThat(result.getRefundStatus()).isEqualTo("REFUNDED");
        assertThat(result.isInventoryReleased()).isTrue();
        verify(eventRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void safelyExpiresAnUnlinkedCheckoutAfterTheProviderSafetyWindow() {
        Booking booking = pendingBooking();
        booking.setPaymentExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        booking.getEvent().setTicketQuantity(8);
        when(bookingRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(booking));
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(booking.getEvent()));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        boolean expired = service.expireUnlinkedCheckoutAfterSafetyWindow(88L);

        assertThat(expired).isTrue();
        assertThat(booking.getStatus()).isEqualTo("PAYMENT_EXPIRED");
        assertThat(booking.getPaymentStatus()).isEqualTo("EXPIRED");
        assertThat(booking.isInventoryReleased()).isTrue();
        assertThat(booking.getEvent().getTicketQuantity()).isEqualTo(10);
    }

    @Test
    void neverExpiresAnUnlinkedCheckoutInsideTheSafetyWindow() {
        Booking booking = pendingBooking();
        booking.setPaymentExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
        when(bookingRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(booking));

        boolean expired = service.expireUnlinkedCheckoutAfterSafetyWindow(88L);

        assertThat(expired).isFalse();
        assertThat(booking.getStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.isInventoryReleased()).isFalse();
        verifyNoInteractions(eventRepository);
    }

    @Test
    void partialRefundCannotBeDowngradedByLaterFailedWebhook() {
        Booking booking = pendingBooking();
        booking.setStatus("CONFIRMED");
        booking.setPaymentStatus("PAID");
        booking.setInventoryReleased(true);
        when(bookingRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.recordRefund(88L, "re_123", "succeeded", 2500L, false, "Cancelled");
        Booking result = service.recordRefund(88L, "re_123", "failed", 2500L, false, "Cancelled");

        assertThat(result.getStatus()).isEqualTo("CANCELLED");
        assertThat(result.getRefundStatus()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(result.getPaymentStatus()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(result.getRefundAmount()).isEqualTo(25.0);
    }

    @Test
    void fullRefundIsTerminalAgainstLaterPendingWebhook() {
        Booking booking = pendingBooking();
        booking.setStatus("CONFIRMED");
        booking.setPaymentStatus("PAID");
        booking.setInventoryReleased(true);
        when(bookingRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.recordRefund(88L, "re_123", "succeeded", 5000L, false, "Cancelled");
        Booking result = service.recordRefund(88L, "re_123", "pending", 5000L, false, "Cancelled");

        assertThat(result.getStatus()).isEqualTo("REFUNDED");
        assertThat(result.getRefundStatus()).isEqualTo("REFUNDED");
        assertThat(result.getPaymentStatus()).isEqualTo("REFUNDED");
    }

    @Test
    void distinctPartialRefundsAreAggregatedWithoutDoubleCountingRedelivery() {
        Booking booking = pendingBooking();
        booking.setStatus("CONFIRMED");
        booking.setPaymentStatus("PAID");
        booking.setInventoryReleased(true);
        when(bookingRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.recordRefund(88L, "re_first", "succeeded", 2_000L, false, "Cancelled");
        service.recordRefund(88L, "re_second", "succeeded", 3_000L, false, "Cancelled");
        Booking redelivered = service.recordRefund(
                88L, "re_first", "succeeded", 2_000L, false, "Cancelled"
        );

        assertThat(redelivered.getStatus()).isEqualTo("REFUNDED");
        assertThat(redelivered.getRefundStatus()).isEqualTo("REFUNDED");
        assertThat(redelivered.getRefundAmount()).isEqualTo(50.0);
    }

    private Event bookableEvent() {
        Event event = new Event();
        event.setId(10L);
        event.setTitle("Production Engineering Summit");
        event.setDate(LocalDate.now().plusDays(30));
        event.setStatus("ACTIVE");
        event.setApprovalStatus("APPROVED");
        event.setTicketQuantity(10);
        event.setTicketPrice(25.0);
        return event;
    }

    private Booking pendingBooking() {
        User user = new User();
        user.setId(7L);
        Event event = bookableEvent();
        Host host = new Host();
        host.setId(3L);
        event.setHost(host);

        Booking booking = new Booking();
        booking.setId(88L);
        booking.setReference("booking-reference");
        booking.setClientRequestId("request_12345678");
        booking.setUser(user);
        booking.setEvent(event);
        booking.setQuantity(2);
        booking.setSeatNumbers("A1,A2");
        booking.setPaymentAmountMinor(5000L);
        booking.setCurrency("AUD");
        booking.setStatus("PENDING_PAYMENT");
        booking.setPaymentStatus("PENDING");
        booking.setRefundStatus("NOT_REQUIRED");
        return booking;
    }
}
