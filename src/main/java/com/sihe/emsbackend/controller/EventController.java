package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.dto.PublicEventResponse;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.EventService;
import com.sihe.emsbackend.service.HostService;
import com.sihe.emsbackend.service.SeatLayoutService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/events")
public class EventController {

    private final EventService eventService;
    private final HostService hostService;
    private final SeatLayoutService seatLayoutService;

    public EventController(EventService eventService, HostService hostService, SeatLayoutService seatLayoutService) {
        this.eventService = eventService;
        this.hostService = hostService;
        this.seatLayoutService = seatLayoutService;
    }

    @PostMapping("/create")
    public ResponseEntity<?> createEvent(Authentication authentication, @RequestBody Event event) {
        try {
            AuthenticatedPrincipal principal = requireHost(authentication);
            validateEvent(event);
            Host host = hostService.getHostByEmail(principal.getEmail())
                    .orElseThrow(() -> new IllegalArgumentException("Host account not found"));
            event.setId(null);
            event.setHost(host);
            event.setStatus("ACTIVE");
            event.setApprovalStatus("PENDING");
            return ResponseEntity.status(HttpStatus.CREATED).body(eventService.createEvent(event));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(exception.getMessage());
        }
    }

    @GetMapping("/all")
    public List<PublicEventResponse> getAllEvents() {
        return eventService.getAllEvents().stream()
                .map(PublicEventResponse::from)
                .toList();
    }

    @GetMapping("/host/{hostId}")
    public ResponseEntity<?> getEventsByHost(Authentication authentication, @PathVariable Long hostId) {
        AuthenticatedPrincipal principal = requireHost(authentication);
        if (!principal.getId().equals(hostId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("You cannot access another host's events");
        }
        return ResponseEntity.ok(eventService.getEventsByHostId(hostId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getEvent(@PathVariable Long id) {
        return eventService.getEventById(id)
                .filter(event -> "APPROVED".equalsIgnoreCase(event.getApprovalStatus()))
                .filter(event -> "ACTIVE".equalsIgnoreCase(event.getStatus()))
                .<ResponseEntity<?>>map(event -> ResponseEntity.ok(PublicEventResponse.from(event)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/seat-layout")
    public ResponseEntity<?> getSeatLayout(@PathVariable Long id) {
        return eventService.getEventById(id)
                .filter(event -> "APPROVED".equalsIgnoreCase(event.getApprovalStatus()))
                .filter(event -> "ACTIVE".equalsIgnoreCase(event.getStatus()))
                .<ResponseEntity<?>>map(event -> ResponseEntity.ok(seatLayoutService.buildSeatLayout(event)))
                .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND).body("Event not found"));
    }

    private void validateEvent(Event event) {
        if (event.getTitle() == null || event.getTitle().isBlank() || event.getTitle().length() > 160) {
            throw new IllegalArgumentException("Event title is required and must be under 160 characters");
        }
        if (event.getCategory() == null || event.getCategory().isBlank()) {
            throw new IllegalArgumentException("Event category is required");
        }
        if (event.getCategory().length() > 100) {
            throw new IllegalArgumentException("Event category must be 100 characters or fewer");
        }
        if (event.getDate() == null || !event.getDate().isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("Event date must be in the future");
        }
        if (event.getLocation() == null || event.getLocation().isBlank()) {
            throw new IllegalArgumentException("Event location is required");
        }
        if (event.getLocation().length() > 500) {
            throw new IllegalArgumentException("Event location must be 500 characters or fewer");
        }
        if (event.getDescription() != null && event.getDescription().length() > 5000) {
            throw new IllegalArgumentException("Event description must be 5000 characters or fewer");
        }
        if (event.getImageUrl() != null && event.getImageUrl().length() > 2048) {
            throw new IllegalArgumentException("Event image URL is too long");
        }
        if (event.getTicketQuantity() == null
                || event.getTicketQuantity() < 1
                || event.getTicketQuantity() > 10_000) {
            throw new IllegalArgumentException("Ticket quantity must be between 1 and 10,000");
        }
        if (event.getTicketPrice() == null
                || !Double.isFinite(event.getTicketPrice())
                || event.getTicketPrice() < 0
                || event.getTicketPrice() > 999_999.99) {
            throw new IllegalArgumentException("Ticket price must be a finite AUD amount between 0 and 999,999.99");
        }
    }

    private AuthenticatedPrincipal requireHost(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedPrincipal principal)
                || !"HOST".equals(principal.getType())) {
            throw new SecurityException("A host account is required");
        }
        return principal;
    }
}
