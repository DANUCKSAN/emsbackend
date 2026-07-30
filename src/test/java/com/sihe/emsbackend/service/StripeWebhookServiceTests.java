package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Booking;
import com.sihe.emsbackend.repository.BookingRepository;
import com.sihe.emsbackend.repository.StripeWebhookEventRepository;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeWebhookServiceTests {

    @Mock StripeWebhookEventRepository webhookEventRepository;
    @Mock BookingRepository bookingRepository;
    @Mock BookingReservationService bookingReservationService;
    @Mock com.stripe.model.Event stripeEvent;
    @Mock EventDataObjectDeserializer deserializer;

    private StripeWebhookService service;

    @BeforeEach
    void setUp() {
        service = new StripeWebhookService(
                webhookEventRepository,
                bookingRepository,
                bookingReservationService
        );
        when(stripeEvent.getId()).thenReturn("evt_123");
        when(webhookEventRepository.existsById("evt_123")).thenReturn(false);
    }

    @Test
    void unsupportedEventIsIgnoredWithoutBeingMarkedProcessed() {
        when(stripeEvent.getType()).thenReturn("payment_intent.created");

        StripeWebhookService.ProcessingResult result = service.process(stripeEvent);

        assertThat(result).isEqualTo(StripeWebhookService.ProcessingResult.IGNORED);
        verify(webhookEventRepository, never()).saveAndFlush(any());
    }

    @Test
    void expectedObjectDeserializationFailureIsNotMarkedProcessed() {
        when(stripeEvent.getType()).thenReturn("checkout.session.expired");
        when(stripeEvent.getDataObjectDeserializer()).thenReturn(deserializer);
        when(deserializer.getObject()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.process(stripeEvent))
                .isInstanceOf(StripeWebhookService.WebhookProcessingException.class)
                .hasMessageContaining("could not be deserialized");
        verify(webhookEventRepository, never()).saveAndFlush(any());
    }

    @Test
    void mismatchedExpectedObjectIsNotMarkedProcessed() {
        Refund refund = new Refund();
        when(stripeEvent.getType()).thenReturn("checkout.session.expired");
        when(stripeEvent.getDataObjectDeserializer()).thenReturn(deserializer);
        when(deserializer.getObject()).thenReturn(Optional.of(refund));

        assertThatThrownBy(() -> service.process(stripeEvent))
                .isInstanceOf(StripeWebhookService.WebhookProcessingException.class)
                .hasMessageContaining("expected Checkout Session");
        verify(webhookEventRepository, never()).saveAndFlush(any());
    }

    @Test
    void unmatchedCheckoutIsNotMarkedProcessed() {
        Session session = new Session();
        session.setId("cs_unknown");
        session.setStatus("expired");
        when(stripeEvent.getType()).thenReturn("checkout.session.expired");
        when(stripeEvent.getDataObjectDeserializer()).thenReturn(deserializer);
        when(deserializer.getObject()).thenReturn(Optional.of(session));
        when(bookingRepository.findByStripeCheckoutSessionId("cs_unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.process(stripeEvent))
                .isInstanceOf(StripeWebhookService.WebhookProcessingException.class)
                .hasMessageContaining("did not match a local booking");
        verify(webhookEventRepository, never()).saveAndFlush(any());
        verify(bookingReservationService, never()).expirePayment(any(), any());
    }

    @Test
    void refundAmountInMinorUnitsIsPassedToMonotonicTransition() {
        Refund refund = new Refund();
        refund.setId("re_123");
        refund.setPaymentIntent("pi_123");
        refund.setStatus("succeeded");
        refund.setAmount(5_000L);
        Booking booking = new Booking();
        booking.setId(88L);
        booking.setCancellationReason("Event cancelled");

        when(stripeEvent.getType()).thenReturn("refund.updated");
        when(stripeEvent.getDataObjectDeserializer()).thenReturn(deserializer);
        when(deserializer.getObject()).thenReturn(Optional.of(refund));
        when(bookingRepository.findByStripePaymentIntentId("pi_123")).thenReturn(Optional.of(booking));

        StripeWebhookService.ProcessingResult result = service.process(stripeEvent);

        assertThat(result).isEqualTo(StripeWebhookService.ProcessingResult.PROCESSED);
        verify(bookingReservationService).recordRefund(
                88L, "re_123", "succeeded", 5_000L, false, "Event cancelled"
        );
        verify(webhookEventRepository).saveAndFlush(any());
    }
}
