package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Service
public class EventCancellationService {

    private final EventRepository eventRepository;
    private final BookingRepository bookingRepository;
    private final StripePaymentService stripePaymentService;
    private final TransactionTemplate transactionTemplate;

    public EventCancellationService(
            EventRepository eventRepository,
            BookingRepository bookingRepository,
            StripePaymentService stripePaymentService,
            PlatformTransactionManager transactionManager
    ) {
        this.eventRepository = eventRepository;
        this.bookingRepository = bookingRepository;
        this.stripePaymentService = stripePaymentService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Stops sales atomically before doing provider I/O. A partial provider outage
     * therefore cannot reopen sales, and a later call can safely retry failures.
     */
    public CancellationReport cancelEvent(Long eventId, Long hostId, String reason) {
        String normalizedReason = normalizeReason(reason);
        CancellationTarget target = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Event event = eventRepository.findByIdForUpdate(eventId)
                    .orElseThrow(() -> new IllegalArgumentException("Event not found"));
            if (event.getHost() == null || !event.getHost().getId().equals(hostId)) {
                throw new SecurityException("You cannot cancel this event");
            }

            event.setStatus("CANCELLED");
            eventRepository.saveAndFlush(event);
            List<BookingTarget> bookings = bookingRepository.findByEventId(eventId).stream()
                    .map(booking -> new BookingTarget(booking.getId(), booking.getReference()))
                    .toList();
            return new CancellationTarget(event.getId(), event.getTitle(), bookings);
        }));

        int pendingSessionsExpired = 0;
        int refundsSubmitted = 0;
        int refundsAlreadyPending = 0;
        int freeBookingsCancelled = 0;
        int alreadySettled = 0;
        List<CancellationFailure> failures = new ArrayList<>();

        for (BookingTarget booking : target.bookings()) {
            try {
                StripePaymentService.EventCancellationAction action =
                        stripePaymentService.cancelBookingForEvent(
                                booking.bookingId(), hostId, normalizedReason
                        );
                switch (action.outcome()) {
                    case PENDING_SESSION_EXPIRED -> pendingSessionsExpired++;
                    case REFUND_SUBMITTED -> refundsSubmitted++;
                    case REFUND_ALREADY_PENDING -> refundsAlreadyPending++;
                    case FREE_BOOKING_CANCELLED -> freeBookingsCancelled++;
                    case ALREADY_SETTLED -> alreadySettled++;
                }
            } catch (StripePaymentService.PaymentProviderException
                     | IllegalStateException
                     | IllegalArgumentException exception) {
                failures.add(new CancellationFailure(
                        booking.bookingId(), booking.reference(), exception.getMessage()
                ));
            }
        }

        return new CancellationReport(
                target.eventId(),
                target.eventTitle(),
                "CANCELLED",
                target.bookings().size(),
                pendingSessionsExpired,
                refundsSubmitted,
                refundsAlreadyPending,
                freeBookingsCancelled,
                alreadySettled,
                0,
                failures.isEmpty(),
                failures
        );
    }

    private String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A cancellation reason is required");
        }
        String normalized = reason.trim();
        if (normalized.length() > 255) {
            throw new IllegalArgumentException("Cancellation reason must be 255 characters or fewer");
        }
        return normalized;
    }

    private record CancellationTarget(Long eventId, String eventTitle, List<BookingTarget> bookings) {}

    private record BookingTarget(Long bookingId, String reference) {}

    public record CancellationFailure(Long bookingId, String bookingReference, String reason) {}

    public record CancellationReport(
            Long eventId,
            String eventTitle,
            String eventStatus,
            int affectedBookings,
            int pendingSessionsExpired,
            int refundsSubmitted,
            int refundsAlreadyPending,
            int freeBookingsCancelled,
            int alreadySettled,
            int notificationsQueued,
            boolean complete,
            List<CancellationFailure> failures
    ) {}
}
