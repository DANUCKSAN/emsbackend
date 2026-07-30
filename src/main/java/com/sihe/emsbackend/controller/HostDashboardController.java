package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import com.sihe.emsbackend.repository.HostRepository;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.EventCancellationService;
import com.sihe.emsbackend.service.StripePaymentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@RestController
@RequestMapping("/api/host-dashboard")
public class HostDashboardController {

    private final HostRepository hostRepository;
    private final EventRepository eventRepository;
    private final BookingRepository bookingRepository;
    private final StripePaymentService stripePaymentService;
    private final EventCancellationService eventCancellationService;

    public HostDashboardController(
            HostRepository hostRepository,
            EventRepository eventRepository,
            BookingRepository bookingRepository,
            StripePaymentService stripePaymentService,
            EventCancellationService eventCancellationService
    ) {
        this.hostRepository = hostRepository;
        this.eventRepository = eventRepository;
        this.bookingRepository = bookingRepository;
        this.stripePaymentService = stripePaymentService;
        this.eventCancellationService = eventCancellationService;
    }

    @GetMapping("/{hostId}")
    public ResponseEntity<?> getDashboard(Authentication authentication, @PathVariable Long hostId) {
        requireMatchingHost(authentication, hostId);
        Optional<Host> optHost = hostRepository.findById(hostId);
        if (optHost.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Host not found");
        }

        List<Event> events = eventRepository.findByHostId(hostId)
                .stream()
                .sorted(Comparator.comparing(Event::getDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        List<Booking> bookings = bookingRepository.findByEventHostId(hostId);

        long activeEvents = events.stream().filter(event -> !"CANCELLED".equalsIgnoreCase(event.getStatus())).count();
        long cancelledEvents = events.stream().filter(event -> "CANCELLED".equalsIgnoreCase(event.getStatus())).count();
        long totalBookings = bookings.stream().filter(booking -> !"REFUNDED".equalsIgnoreCase(booking.getStatus())).count();
        long pendingRefunds = bookings.stream().filter(booking -> "PENDING".equalsIgnoreCase(booking.getRefundStatus())).count();
        long refundedBookings = bookings.stream().filter(booking -> "REFUNDED".equalsIgnoreCase(booking.getRefundStatus())).count();

        long revenueMinor = bookings.stream()
                .filter(booking -> "CONFIRMED".equalsIgnoreCase(booking.getStatus()))
                .mapToLong(booking -> booking.getPaymentAmountMinor() == null ? 0 : booking.getPaymentAmountMinor())
                .sum();

        long refundsMinor = bookings.stream()
                .mapToLong(booking -> toMinorUnits(booking.getRefundAmount()))
                .sum();

        int totalCapacity = events.stream().mapToInt(event -> event.getTicketQuantity() == null ? 0 : event.getTicketQuantity()).sum();

        HostDashboardResponse response = new HostDashboardResponse(
                new DashboardStats(
                        activeEvents,
                        cancelledEvents,
                        totalBookings,
                        pendingRefunds,
                        refundedBookings,
                        toMajorUnits(revenueMinor),
                        toMajorUnits(refundsMinor),
                        totalCapacity
                ),
                events,
                bookings.stream().map(this::toHostBookingResponse).toList()
        );

        return ResponseEntity.ok(response);
    }

    @PutMapping("/events/{eventId}")
    @Transactional
    public ResponseEntity<?> updateEvent(Authentication authentication, @PathVariable Long eventId, @RequestBody Event updatedEvent) {
        AuthenticatedPrincipal principal = requireHost(authentication);
        Optional<Event> optEvent = eventRepository.findByIdForUpdate(eventId);
        if (optEvent.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Event not found");
        }

        Event event = optEvent.get();
        if (event.getHost() == null || !event.getHost().getId().equals(principal.getId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("You cannot update this event");
        }
        String validationError = validateEventUpdate(updatedEvent);
        if (validationError != null) {
            return ResponseEntity.badRequest().body(validationError);
        }
        if (updatedEvent.getStatus() != null
                && !updatedEvent.getStatus().isBlank()
                && !updatedEvent.getStatus().equalsIgnoreCase(event.getStatus())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Event status must be changed through a dedicated lifecycle action");
        }
        boolean hasReservations = !bookingRepository.findByEventId(eventId).isEmpty();
        if (hasReservations && hasMaterialSalesChange(event, updatedEvent)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Core event and pricing details cannot be changed after a booking or payment hold exists");
        }
        event.setTitle(updatedEvent.getTitle());
        event.setCategory(updatedEvent.getCategory());
        event.setDate(updatedEvent.getDate());
        event.setLocation(updatedEvent.getLocation());
        event.setDescription(updatedEvent.getDescription());
        event.setImageUrl(updatedEvent.getImageUrl());
        event.setTicketPrice(updatedEvent.getTicketPrice());
        event.setTicketQuantity(updatedEvent.getTicketQuantity());
        if (!hasReservations) {
            event.setApprovalStatus("PENDING");
        }

        return ResponseEntity.ok(eventRepository.save(event));
    }

    @PatchMapping("/events/{eventId}/cancel")
    public ResponseEntity<?> cancelEventByHost(Authentication authentication, @PathVariable Long eventId, @RequestBody CancelEventRequest request) {
        try {
            AuthenticatedPrincipal principal = requireHost(authentication);
            EventCancellationService.CancellationReport report = eventCancellationService.cancelEvent(
                    eventId,
                    principal.getId(),
                    request == null ? null : request.getReason()
            );
            return report.complete()
                    ? ResponseEntity.ok(report)
                    : ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(report);
        } catch (SecurityException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(exception.getMessage());
        } catch (IllegalArgumentException exception) {
            HttpStatus status = "Event not found".equals(exception.getMessage())
                    ? HttpStatus.NOT_FOUND
                    : HttpStatus.BAD_REQUEST;
            return ResponseEntity.status(status).body(exception.getMessage());
        }
    }

    @PatchMapping("/bookings/{bookingId}/refund")
    public ResponseEntity<?> updateRefundStatus(Authentication authentication, @PathVariable Long bookingId, @RequestBody RefundRequest request) {
        try {
            AuthenticatedPrincipal principal = requireHost(authentication);
            Booking booking = stripePaymentService.refundForHost(
                    bookingId,
                    principal.getId(),
                    request == null ? null : request.getReason()
            );
            return ResponseEntity.ok(toHostBookingResponse(booking));
        } catch (SecurityException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(exception.getMessage());
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(exception.getMessage());
        } catch (StripePaymentService.PaymentProviderException exception) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(exception.getMessage());
        }
    }

    public static class DashboardStats {
        private long activeEvents;
        private long cancelledEvents;
        private long totalBookings;
        private long pendingRefunds;
        private long refundedBookings;
        private double revenue;
        private double refunds;
        private int availableSeats;

        public DashboardStats(long activeEvents, long cancelledEvents, long totalBookings, long pendingRefunds, long refundedBookings, double revenue, double refunds, int availableSeats) {
            this.activeEvents = activeEvents;
            this.cancelledEvents = cancelledEvents;
            this.totalBookings = totalBookings;
            this.pendingRefunds = pendingRefunds;
            this.refundedBookings = refundedBookings;
            this.revenue = revenue;
            this.refunds = refunds;
            this.availableSeats = availableSeats;
        }

        public long getActiveEvents() { return activeEvents; }
        public long getCancelledEvents() { return cancelledEvents; }
        public long getTotalBookings() { return totalBookings; }
        public long getPendingRefunds() { return pendingRefunds; }
        public long getRefundedBookings() { return refundedBookings; }
        public double getRevenue() { return revenue; }
        public double getRefunds() { return refunds; }
        public int getAvailableSeats() { return availableSeats; }
    }

    public static class HostDashboardResponse {
        private DashboardStats stats;
        private List<Event> events;
        private List<HostBookingResponse> bookings;

        public HostDashboardResponse(DashboardStats stats, List<Event> events, List<HostBookingResponse> bookings) {
            this.stats = stats;
            this.events = events;
            this.bookings = bookings;
        }

        public DashboardStats getStats() { return stats; }
        public List<Event> getEvents() { return events; }
        public List<HostBookingResponse> getBookings() { return bookings; }
    }

    public static class CancelEventRequest {
        private String reason;

        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    public static class RefundRequest {
        private String reason;

        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    private AuthenticatedPrincipal requireHost(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedPrincipal principal)
                || !"HOST".equals(principal.getType())) {
            throw new SecurityException("A host account is required");
        }
        return principal;
    }

    private void requireMatchingHost(Authentication authentication, Long hostId) {
        AuthenticatedPrincipal principal = requireHost(authentication);
        if (!principal.getId().equals(hostId)) {
            throw new SecurityException("You cannot access another host's dashboard");
        }
    }

    private boolean hasMaterialSalesChange(Event current, Event updated) {
        return !Objects.equals(current.getTitle(), updated.getTitle())
                || !Objects.equals(current.getCategory(), updated.getCategory())
                || !Objects.equals(current.getDate(), updated.getDate())
                || !Objects.equals(current.getLocation(), updated.getLocation())
                || !Objects.equals(current.getTicketPrice(), updated.getTicketPrice())
                || !Objects.equals(current.getTicketQuantity(), updated.getTicketQuantity());
    }

    private String validateEventUpdate(Event event) {
        if (event == null) {
            return "Event details are required";
        }
        if (event.getTitle() == null || event.getTitle().isBlank() || event.getTitle().length() > 160) {
            return "Event title is required and must be under 160 characters";
        }
        if (event.getCategory() == null || event.getCategory().isBlank()) {
            return "Event category is required";
        }
        if (event.getCategory().length() > 100) {
            return "Event category must be 100 characters or fewer";
        }
        if (event.getDate() == null || !event.getDate().isAfter(java.time.LocalDate.now())) {
            return "Event date must be in the future";
        }
        if (event.getLocation() == null || event.getLocation().isBlank()) {
            return "Event location is required";
        }
        if (event.getLocation().length() > 500) {
            return "Event location must be 500 characters or fewer";
        }
        if (event.getDescription() != null && event.getDescription().length() > 5000) {
            return "Event description must be 5000 characters or fewer";
        }
        if (event.getImageUrl() != null && event.getImageUrl().length() > 2048) {
            return "Event image URL is too long";
        }
        if (event.getTicketQuantity() == null
                || event.getTicketQuantity() < 1
                || event.getTicketQuantity() > 10_000) {
            return "Ticket quantity must be between 1 and 10,000";
        }
        if (event.getTicketPrice() == null
                || !Double.isFinite(event.getTicketPrice())
                || event.getTicketPrice() < 0
                || event.getTicketPrice() > 999_999.99) {
            return "Ticket price must be a finite AUD amount between 0 and 999,999.99";
        }
        return null;
    }

    private HostBookingResponse toHostBookingResponse(Booking booking) {
        Event event = booking.getEvent();
        return new HostBookingResponse(
                booking.getId(),
                booking.getReference(),
                new HostBookingEvent(event.getId(), event.getTitle()),
                new HostBookingCustomer(
                        booking.getUser().getFirstName(),
                        booking.getUser().getLastName(),
                        booking.getUser().getEmail()
                ),
                booking.getQuantity(),
                booking.getSeatNumberList(),
                booking.getPaymentAmountMinor() == null
                        ? booking.getTotalPrice()
                        : toMajorUnits(booking.getPaymentAmountMinor()),
                booking.getCreatedAt(),
                booking.getStatus(),
                booking.getPaymentStatus(),
                booking.getRefundStatus(),
                booking.getRefundAmount(),
                booking.getNotificationMessage()
        );
    }

    public record HostBookingEvent(Long id, String title) {}

    public record HostBookingCustomer(String firstName, String lastName, String email) {}

    public record HostBookingResponse(
            Long id,
            String reference,
            HostBookingEvent event,
            HostBookingCustomer user,
            Integer quantity,
            List<String> selectedSeats,
            Double totalPrice,
            java.time.LocalDateTime createdAt,
            String status,
            String paymentStatus,
            String refundStatus,
            Double refundAmount,
            String notificationMessage
    ) {}

    private static long toMinorUnits(Double amount) {
        if (amount == null) {
            return 0;
        }
        return BigDecimal.valueOf(amount)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    private static double toMajorUnits(long amountMinor) {
        return BigDecimal.valueOf(amountMinor, 2).doubleValue();
    }
}
