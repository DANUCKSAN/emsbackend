package com.sihe.emsbackend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.model.Event;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.EventRepository;
import com.sihe.emsbackend.repository.HostRepository;
import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.EventCancellationService;
import com.sihe.emsbackend.service.StripePaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HostDashboardControllerTests {

    @Mock HostRepository hostRepository;
    @Mock EventRepository eventRepository;
    @Mock BookingRepository bookingRepository;
    @Mock StripePaymentService stripePaymentService;
    @Mock EventCancellationService eventCancellationService;
    @Mock Authentication authentication;

    private HostDashboardController controller;

    @BeforeEach
    void setUp() {
        controller = new HostDashboardController(
                hostRepository,
                eventRepository,
                bookingRepository,
                stripePaymentService,
                eventCancellationService
        );
        when(authentication.getPrincipal()).thenReturn(
                new AuthenticatedPrincipal(3L, "HOST", "host@example.com")
        );
    }

    @Test
    void hostBookingProjectionDoesNotExposeStripeOrIdempotencyInternals() throws Exception {
        Host host = new Host();
        host.setId(3L);
        Event event = new Event();
        event.setId(10L);
        event.setHost(host);
        event.setTitle("Production Engineering Summit");
        event.setDate(LocalDate.now().plusDays(30));
        event.setStatus("ACTIVE");
        event.setTicketQuantity(8);

        User user = new User();
        user.setId(7L);
        user.setFirstName("Ada");
        user.setLastName("Lovelace");
        user.setEmail("ada@example.com");

        Booking booking = new Booking();
        booking.setId(88L);
        booking.setReference("public-reference");
        booking.setClientRequestId("secret-idempotency-key");
        booking.setStripeCheckoutSessionId("cs_secret");
        booking.setStripeCheckoutUrl("https://checkout.stripe.example/secret");
        booking.setStripePaymentIntentId("pi_secret");
        booking.setStripeRefundId("re_secret");
        booking.setEvent(event);
        booking.setUser(user);
        booking.setQuantity(2);
        booking.setSeatNumbers("A1,A2");
        booking.setPaymentAmountMinor(5_000L);
        booking.setTotalPrice(50.0);
        booking.setCreatedAt(LocalDateTime.now());
        booking.setStatus("CONFIRMED");
        booking.setPaymentStatus("PAID");
        booking.setRefundStatus("NOT_REQUIRED");

        when(hostRepository.findById(3L)).thenReturn(Optional.of(host));
        when(eventRepository.findByHostId(3L)).thenReturn(List.of(event));
        when(bookingRepository.findByEventHostId(3L)).thenReturn(List.of(booking));

        ResponseEntity<?> response = controller.getDashboard(authentication, 3L);
        JsonNode bookingJson = new ObjectMapper()
                .findAndRegisterModules()
                .valueToTree(response.getBody())
                .path("bookings")
                .get(0);

        assertThat(bookingJson.path("reference").asText()).isEqualTo("public-reference");
        assertThat(bookingJson.path("event").path("title").asText())
                .isEqualTo("Production Engineering Summit");
        assertThat(bookingJson.path("user").path("email").asText()).isEqualTo("ada@example.com");
        assertThat(bookingJson.path("selectedSeats").size()).isEqualTo(2);
        assertThat(bookingJson.has("clientRequestId")).isFalse();
        assertThat(bookingJson.has("stripeCheckoutSessionId")).isFalse();
        assertThat(bookingJson.has("stripeCheckoutUrl")).isFalse();
        assertThat(bookingJson.has("stripePaymentIntentId")).isFalse();
        assertThat(bookingJson.has("stripeRefundId")).isFalse();
        assertThat(bookingJson.has("inventoryReleased")).isFalse();
        assertThat(bookingJson.has("version")).isFalse();
    }
}
