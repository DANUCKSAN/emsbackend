package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import com.sihe.emsbackend.repository.UserRepository;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.SeatLayoutService;
import com.sihe.emsbackend.service.StripePaymentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/bookings")
public class BookingController {

    private final BookingRepository bookingRepository;
    private final EventRepository eventRepository;
    private final UserRepository userRepository;
    private final SeatLayoutService seatLayoutService;
    private final StripePaymentService stripePaymentService;

    public BookingController(
            BookingRepository bookingRepository,
            EventRepository eventRepository,
            UserRepository userRepository,
            SeatLayoutService seatLayoutService,
            StripePaymentService stripePaymentService
    ) {
        this.bookingRepository = bookingRepository;
        this.eventRepository = eventRepository;
        this.userRepository = userRepository;
        this.seatLayoutService = seatLayoutService;
        this.stripePaymentService = stripePaymentService;
    }

    @GetMapping("/me")
    public ResponseEntity<?> getMyBookings(Authentication authentication) {
        try {
            AuthenticatedPrincipal principal = requireUser(authentication);
            User user = userRepository.findById(principal.getId())
                    .orElseThrow(() -> new IllegalArgumentException("User account not found"));
            return ResponseEntity.ok(
                    bookingRepository.findByUserOrderByCreatedAtDesc(user).stream()
                            .map(this::toBookingResponse)
                            .toList()
            );
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(exception.getMessage());
        }
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<?> getBookingsByUser(
            Authentication authentication,
            @PathVariable Long userId
    ) {
        AuthenticatedPrincipal principal = requireUser(authentication);
        if (!principal.getId().equals(userId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("You cannot access another user's bookings");
        }
        return getMyBookings(authentication);
    }

    @GetMapping("/layout/{eventId}")
    public ResponseEntity<Object> getSeatLayout(@PathVariable Long eventId) {
        return eventRepository.findById(eventId)
                .filter(event -> "APPROVED".equalsIgnoreCase(event.getApprovalStatus()))
                .filter(event -> "ACTIVE".equalsIgnoreCase(event.getStatus()))
                .filter(event -> event.getDate() != null && !event.getDate().isBefore(LocalDate.now()))
                .<ResponseEntity<Object>>map(event -> ResponseEntity.ok(seatLayoutService.buildSeatLayout(event)))
                .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND).body("Event not found"));
    }

    @GetMapping("/{bookingId}")
    public ResponseEntity<?> getBookingById(
            Authentication authentication,
            @PathVariable Long bookingId
    ) {
        AuthenticatedPrincipal principal = requireUser(authentication);
        Booking booking = bookingRepository.findById(bookingId).orElse(null);
        if (booking == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Booking not found");
        }
        if (!booking.getUser().getId().equals(principal.getId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("You cannot access this booking");
        }
        return ResponseEntity.ok(toBookingResponse(booking));
    }

    @DeleteMapping("/{bookingId}")
    public ResponseEntity<?> cancelBooking(
            Authentication authentication,
            @PathVariable Long bookingId,
            @RequestParam(required = false) String reason
    ) {
        try {
            AuthenticatedPrincipal principal = requireUser(authentication);
            Booking booking = stripePaymentService.cancelAndRefundUser(
                    bookingId,
                    principal.getId(),
                    reason
            );
            return ResponseEntity.ok(toBookingResponse(booking));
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

    public BookingResponse toBookingResponse(Booking booking) {
        Event event = booking.getEvent();
        User user = booking.getUser();
        EventSummary eventSummary = new EventSummary(
                event.getId(),
                event.getTitle(),
                event.getCategory(),
                event.getDate(),
                event.getLocation(),
                event.getImageUrl()
        );
        return new BookingResponse(
                booking.getId(),
                booking.getReference(),
                eventSummary,
                event.getId(),
                event.getTitle(),
                event.getCategory(),
                event.getDate(),
                event.getLocation(),
                event.getImageUrl(),
                booking.getQuantity(),
                booking.getUnitPrice() == null ? event.getTicketPrice() : booking.getUnitPrice(),
                booking.getTotalPrice(),
                event.getTicketQuantity(),
                booking.getCreatedAt(),
                user.getFirstName(),
                user.getLastName(),
                user.getEmail(),
                booking.getStatus(),
                booking.getPaymentStatus(),
                booking.getRefundStatus(),
                booking.getRefundAmount(),
                booking.getNotificationMessage(),
                booking.getSeatNumberList()
        );
    }

    private AuthenticatedPrincipal requireUser(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedPrincipal principal)
                || !"USER".equals(principal.getType())) {
            throw new SecurityException("A customer account is required");
        }
        return principal;
    }

    public record EventSummary(
            Long id,
            String title,
            String category,
            LocalDate date,
            String location,
            String imageUrl
    ) {}

    public record BookingResponse(
            Long id,
            String reference,
            EventSummary event,
            Long eventId,
            String eventTitle,
            String category,
            LocalDate eventDate,
            String location,
            String imageUrl,
            Integer quantity,
            Double ticketPrice,
            Double totalPrice,
            Integer remainingTickets,
            LocalDateTime bookedAt,
            String firstName,
            String lastName,
            String email,
            String status,
            String paymentStatus,
            String refundStatus,
            Double refundAmount,
            String notificationMessage,
            List<String> selectedSeats
    ) {}
}
