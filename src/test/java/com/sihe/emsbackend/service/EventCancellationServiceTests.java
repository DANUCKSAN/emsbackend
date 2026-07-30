package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventCancellationServiceTests {

    @Mock EventRepository eventRepository;
    @Mock BookingRepository bookingRepository;
    @Mock StripePaymentService stripePaymentService;
    @Mock PlatformTransactionManager transactionManager;
    @Mock TransactionStatus transactionStatus;

    private EventCancellationService service;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);
        service = new EventCancellationService(
                eventRepository,
                bookingRepository,
                stripePaymentService,
                transactionManager
        );
    }

    @Test
    void stopsSalesThenReportsEveryPaymentActionWithoutClaimingNotifications() {
        Event event = hostedEvent();
        Booking paid = booking(88L, "paid-ref");
        Booking pending = booking(89L, "pending-ref");
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        when(bookingRepository.findByEventId(10L)).thenReturn(List.of(paid, pending));
        when(stripePaymentService.cancelBookingForEvent(88L, 3L, "Venue unavailable"))
                .thenReturn(new StripePaymentService.EventCancellationAction(
                        88L,
                        "paid-ref",
                        StripePaymentService.EventCancellationOutcome.REFUND_SUBMITTED
                ));
        when(stripePaymentService.cancelBookingForEvent(89L, 3L, "Venue unavailable"))
                .thenReturn(new StripePaymentService.EventCancellationAction(
                        89L,
                        "pending-ref",
                        StripePaymentService.EventCancellationOutcome.PENDING_SESSION_EXPIRED
                ));

        EventCancellationService.CancellationReport report = service.cancelEvent(
                10L, 3L, "Venue unavailable"
        );

        assertThat(event.getStatus()).isEqualTo("CANCELLED");
        assertThat(report.complete()).isTrue();
        assertThat(report.refundsSubmitted()).isEqualTo(1);
        assertThat(report.pendingSessionsExpired()).isEqualTo(1);
        assertThat(report.notificationsQueued()).isZero();
        InOrder order = inOrder(eventRepository, stripePaymentService);
        order.verify(eventRepository).saveAndFlush(event);
        order.verify(stripePaymentService).cancelBookingForEvent(88L, 3L, "Venue unavailable");
    }

    @Test
    void providerFailureLeavesEventCancelledAndReturnsRetryableFailureReport() {
        Event event = hostedEvent();
        Booking paid = booking(88L, "paid-ref");
        when(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event));
        when(bookingRepository.findByEventId(10L)).thenReturn(List.of(paid));
        when(stripePaymentService.cancelBookingForEvent(88L, 3L, "Venue unavailable"))
                .thenThrow(new StripePaymentService.PaymentProviderException(
                        "The refund could not be submitted; retry is safe."
                ));

        EventCancellationService.CancellationReport report = service.cancelEvent(
                10L, 3L, "Venue unavailable"
        );

        assertThat(event.getStatus()).isEqualTo("CANCELLED");
        assertThat(report.complete()).isFalse();
        assertThat(report.failures()).singleElement()
                .satisfies(failure -> {
                    assertThat(failure.bookingReference()).isEqualTo("paid-ref");
                    assertThat(failure.reason()).contains("retry is safe");
                });
    }

    private Event hostedEvent() {
        Host host = new Host();
        host.setId(3L);
        Event event = new Event();
        event.setId(10L);
        event.setHost(host);
        event.setTitle("Production Engineering Summit");
        event.setStatus("ACTIVE");
        return event;
    }

    private Booking booking(Long id, String reference) {
        Booking booking = new Booking();
        booking.setId(id);
        booking.setReference(reference);
        return booking;
    }
}
