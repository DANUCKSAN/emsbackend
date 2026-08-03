package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.User;
import com.stripe.exception.ApiException;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripePaymentServiceTests {

    @Mock BookingReservationService bookingReservationService;
    @Mock StripeGateway stripeGateway;

    private StripePaymentService service;

    @BeforeEach
    void setUp() {
        service = new StripePaymentService(bookingReservationService, stripeGateway);
        ReflectionTestUtils.setField(service, "stripeSecretKey", "sk_test_example");
        ReflectionTestUtils.setField(service, "frontendUrl", "https://events.example");
        ReflectionTestUtils.setField(service, "checkoutExpirationMinutes", 35);
    }

    @Test
    void checkoutUsesSafeExpiryAndPersistsProviderExpiryExactly() throws Exception {
        Booking booking = pendingBooking();
        when(bookingReservationService.reserve(anyLong(), anyLong(), anyInt(), anyList(), anyString()))
                .thenReturn(booking);

        long providerExpiryEpoch = Instant.now().plusSeconds(2_100).getEpochSecond();
        Session session = checkoutSession("cs_123", "open", "unpaid");
        session.setUrl("https://checkout.stripe.test/cs_123");
        session.setExpiresAt(providerExpiryEpoch);
        when(stripeGateway.createCheckout(any(), any())).thenReturn(session);
        when(bookingReservationService.attachCheckout(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    booking.setStripeCheckoutSessionId(invocation.getArgument(1));
                    booking.setStripeCheckoutUrl(invocation.getArgument(2));
                    booking.setPaymentExpiresAt(invocation.getArgument(3));
                    return booking;
                });

        long before = Instant.now().getEpochSecond();
        StripePaymentService.CheckoutResult result = service.createCheckout(
                7L, 10L, 2, List.of("A1", "A2"), "request_12345678"
        );

        ArgumentCaptor<SessionCreateParams> params = ArgumentCaptor.forClass(SessionCreateParams.class);
        verify(stripeGateway).createCheckout(params.capture(), any());
        assertThat(params.getValue().getExpiresAt()).isGreaterThan(before + (30 * 60));
        assertThat(params.getValue().getExpiresAt()).isLessThanOrEqualTo(before + (35 * 60) + 2);
        assertThat(params.getValue().getCancelUrl())
                .isEqualTo("https://events.example/event/10?payment=cancelled&booking_id=88");
        verify(bookingReservationService).attachCheckout(
                88L,
                "cs_123",
                "https://checkout.stripe.test/cs_123",
                LocalDateTime.ofInstant(Instant.ofEpochSecond(providerExpiryEpoch), ZoneOffset.UTC)
        );
        assertThat(result.checkoutSessionId()).isEqualTo("cs_123");
        assertThat(result.checkoutExpiresAt()).isEqualTo(
                LocalDateTime.ofInstant(Instant.ofEpochSecond(providerExpiryEpoch), ZoneOffset.UTC)
        );
    }

    @Test
    void cancelledCustomerCanResumeAnOwnedOpenCheckout() throws Exception {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_123");
        booking.setStripeCheckoutUrl("https://checkout.stripe.test/cs_123");
        when(bookingReservationService.getOwnedBookingCheckout(88L, 7L)).thenReturn(booking);

        long providerExpiryEpoch = Instant.now().plusSeconds(1_800).getEpochSecond();
        Session open = checkoutSession("cs_123", "open", "unpaid");
        open.setUrl("https://checkout.stripe.test/cs_123");
        open.setExpiresAt(providerExpiryEpoch);
        when(stripeGateway.retrieveCheckout(eq("cs_123"), any())).thenReturn(open);
        when(bookingReservationService.attachCheckout(eq(88L), eq("cs_123"), anyString(), any()))
                .thenAnswer(invocation -> {
                    booking.setStripeCheckoutUrl(invocation.getArgument(2));
                    booking.setPaymentExpiresAt(invocation.getArgument(3));
                    return booking;
                });

        StripePaymentService.CheckoutResult result = service.resumeCheckout(88L, 7L);

        assertThat(result.requiresPayment()).isTrue();
        assertThat(result.checkoutUrl()).isEqualTo("https://checkout.stripe.test/cs_123");
        verify(stripeGateway).retrieveCheckout(eq("cs_123"), any());
    }

    @Test
    void expiredCancelledCheckoutIsClosedLocallyInsteadOfBeingResumed() throws Exception {
        Booking booking = pendingBooking();
        booking.setStripeCheckoutSessionId("cs_expired");
        when(bookingReservationService.getOwnedBookingCheckout(88L, 7L)).thenReturn(booking);
        Session expired = checkoutSession("cs_expired", "expired", "unpaid");
        when(stripeGateway.retrieveCheckout(eq("cs_expired"), any())).thenReturn(expired);

        assertThatThrownBy(() -> service.resumeCheckout(88L, 7L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("expired");
        verify(bookingReservationService).expirePayment("cs_expired", "EXPIRED");
    }

    @Test
    void uncertainProviderFailureRetainsInventoryForIdempotentRetry() throws Exception {
        Booking booking = pendingBooking();
        when(bookingReservationService.reserve(anyLong(), anyLong(), anyInt(), anyList(), anyString()))
                .thenReturn(booking);
        when(stripeGateway.createCheckout(any(), any())).thenThrow(providerFailure());

        assertThatThrownBy(() -> service.createCheckout(
                7L, 10L, 2, List.of("A1", "A2"), "request_12345678"
        )).isInstanceOf(StripePaymentService.PaymentProviderException.class)
                .hasMessageContaining("same request key");
        assertThatThrownBy(() -> service.createCheckout(
                7L, 10L, 2, List.of("A1", "A2"), "request_12345678"
        )).isInstanceOf(StripePaymentService.PaymentProviderException.class);

        verify(bookingReservationService, never()).markCheckoutCreationFailed(anyLong());
        verify(bookingReservationService, never()).expirePayment(anyString(), anyString());
        ArgumentCaptor<SessionCreateParams> params = ArgumentCaptor.forClass(SessionCreateParams.class);
        verify(stripeGateway, times(2)).createCheckout(params.capture(), any());
        assertThat(params.getAllValues().get(0).getExpiresAt())
                .isEqualTo(params.getAllValues().get(1).getExpiresAt());
    }

    @Test
    void expirySweepClosesRemoteOpenSessionBeforeReleasingInventory() throws Exception {
        when(bookingReservationService.findExpiredCheckoutCandidates()).thenReturn(List.of(
                new BookingReservationService.ExpiredCheckoutCandidate(88L, "cs_123", "booking-reference")
        ));
        Session open = checkoutSession("cs_123", "open", "unpaid");
        Session expired = checkoutSession("cs_123", "expired", "unpaid");
        when(stripeGateway.retrieveCheckout(eq("cs_123"), any())).thenReturn(open);
        when(stripeGateway.expireCheckout(eq(open), any())).thenReturn(expired);

        StripePaymentService.ExpirySweepResult result = service.expireStaleCheckouts();

        verify(stripeGateway).expireCheckout(eq(open), any());
        verify(bookingReservationService).expirePayment("cs_123", "EXPIRED");
        assertThat(result.expired()).isEqualTo(1);
        assertThat(result.providerFailures()).isZero();
    }

    @Test
    void expirySweepNeverReleasesWhenStripeIsUnavailable() throws Exception {
        when(bookingReservationService.findExpiredCheckoutCandidates()).thenReturn(List.of(
                new BookingReservationService.ExpiredCheckoutCandidate(88L, "cs_123", "booking-reference")
        ));
        when(stripeGateway.retrieveCheckout(eq("cs_123"), any())).thenThrow(providerFailure());

        StripePaymentService.ExpirySweepResult result = service.expireStaleCheckouts();

        verify(bookingReservationService, never()).expirePayment(anyString(), anyString());
        assertThat(result.providerFailures()).isEqualTo(1);
    }

    @Test
    void expirySweepDefersUnlinkedSessionsBecauseProviderAcceptanceIsUncertain() {
        when(bookingReservationService.findExpiredCheckoutCandidates()).thenReturn(List.of(
                new BookingReservationService.ExpiredCheckoutCandidate(88L, null, "booking-reference")
        ));

        StripePaymentService.ExpirySweepResult result = service.expireStaleCheckouts();

        verifyNoInteractions(stripeGateway);
        verify(bookingReservationService).expireUnlinkedCheckoutAfterSafetyWindow(88L);
        verify(bookingReservationService, never()).expirePayment(anyString(), anyString());
        assertThat(result.deferred()).isEqualTo(1);
    }

    @Test
    void expirySweepReleasesUnlinkedCheckoutAfterSafetyWindow() {
        when(bookingReservationService.findExpiredCheckoutCandidates()).thenReturn(List.of(
                new BookingReservationService.ExpiredCheckoutCandidate(88L, null, "booking-reference")
        ));
        when(bookingReservationService.expireUnlinkedCheckoutAfterSafetyWindow(88L)).thenReturn(true);

        StripePaymentService.ExpirySweepResult result = service.expireStaleCheckouts();

        assertThat(result.expired()).isEqualTo(1);
        assertThat(result.deferred()).isZero();
        verifyNoInteractions(stripeGateway);
    }

    @Test
    void eventCancellationExpiresPendingProviderSessionBeforeLocalRelease() throws Exception {
        BookingReservationService.CancellationSnapshot snapshot = pendingCancellationSnapshot();
        when(bookingReservationService.getHostEventCancellation(88L, 3L)).thenReturn(snapshot);
        Session open = checkoutSession("cs_123", "open", "unpaid");
        Session expired = checkoutSession("cs_123", "expired", "unpaid");
        when(stripeGateway.retrieveCheckout(eq("cs_123"), any())).thenReturn(open);
        when(stripeGateway.expireCheckout(eq(open), any())).thenReturn(expired);

        StripePaymentService.EventCancellationAction result = service.cancelBookingForEvent(
                88L, 3L, "Event cancelled"
        );

        verify(stripeGateway).expireCheckout(eq(open), any());
        verify(bookingReservationService).expirePaymentForEventCancellation(
                "cs_123", "CANCELLED", "Event cancelled"
        );
        assertThat(result.outcome())
                .isEqualTo(StripePaymentService.EventCancellationOutcome.PENDING_SESSION_EXPIRED);
    }

    @Test
    void eventCancellationRetainsPendingInventoryWhenProviderCannotBeReached() throws Exception {
        BookingReservationService.CancellationSnapshot snapshot = pendingCancellationSnapshot();
        when(bookingReservationService.getHostEventCancellation(88L, 3L)).thenReturn(snapshot);
        when(stripeGateway.retrieveCheckout(eq("cs_123"), any())).thenThrow(providerFailure());

        assertThatThrownBy(() -> service.cancelBookingForEvent(88L, 3L, "Event cancelled"))
                .isInstanceOf(StripePaymentService.PaymentProviderException.class)
                .hasMessageContaining("inventory was retained");
        verify(bookingReservationService, never())
                .expirePaymentForEventCancellation(anyString(), anyString(), anyString());
    }

    private Booking pendingBooking() {
        User user = new User();
        user.setId(7L);
        user.setEmail("customer@example.com");

        Event event = new Event();
        event.setId(10L);
        event.setTitle("Production Engineering Summit");
        event.setDate(LocalDate.now().plusDays(30));

        Booking booking = new Booking();
        booking.setId(88L);
        booking.setReference("booking-reference");
        booking.setUser(user);
        booking.setEvent(event);
        booking.setQuantity(2);
        booking.setSeatNumbers("A1,A2");
        booking.setPaymentAmountMinor(5000L);
        booking.setCurrency("AUD");
        booking.setStatus("PENDING_PAYMENT");
        booking.setPaymentStatus("PENDING");
        booking.setPaymentExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(35));
        return booking;
    }

    private Session checkoutSession(String id, String status, String paymentStatus) {
        Session session = new Session();
        session.setId(id);
        session.setStatus(status);
        session.setPaymentStatus(paymentStatus);
        return session;
    }

    private BookingReservationService.CancellationSnapshot pendingCancellationSnapshot() {
        return new BookingReservationService.CancellationSnapshot(
                88L,
                "booking-reference",
                null,
                5_000L,
                "AUD",
                "PENDING",
                "PENDING_PAYMENT",
                "NOT_REQUIRED",
                "cs_123",
                null
        );
    }

    private ApiException providerFailure() {
        return new ApiException("provider unavailable", null, null, 503, null);
    }
}
