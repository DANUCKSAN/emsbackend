package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.security.AuthenticatedPrincipal;
import com.sihe.emsbackend.service.StripePaymentService;
import com.sihe.emsbackend.service.StripeWebhookService;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.net.Webhook;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final StripePaymentService stripePaymentService;
    private final StripeWebhookService stripeWebhookService;

    @Value("${stripe.webhook-secret:}")
    private String webhookSecret;

    public PaymentController(
            StripePaymentService stripePaymentService,
            StripeWebhookService stripeWebhookService
    ) {
        this.stripePaymentService = stripePaymentService;
        this.stripeWebhookService = stripeWebhookService;
    }

    @PostMapping("/checkout-session")
    public ResponseEntity<?> createCheckout(
            Authentication authentication,
            @RequestHeader(name = "Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CheckoutRequest request
    ) {
        try {
            AuthenticatedPrincipal principal = requireUser(authentication);
            return ResponseEntity.ok(stripePaymentService.createCheckout(
                    principal.getId(),
                    request.eventId,
                    request.quantity,
                    request.selectedSeats,
                    idempotencyKey
            ));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(exception.getMessage());
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(exception.getMessage());
        } catch (StripePaymentService.PaymentProviderException exception) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(exception.getMessage());
        }
    }

    @GetMapping("/checkout-session/{sessionId}")
    public ResponseEntity<?> getCheckoutStatus(
            Authentication authentication,
            @PathVariable String sessionId
    ) {
        try {
            AuthenticatedPrincipal principal = requireUser(authentication);
            return ResponseEntity.ok(stripePaymentService.reconcileCheckout(sessionId, principal.getId()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(exception.getMessage());
        } catch (SecurityException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(exception.getMessage());
        } catch (StripePaymentService.PaymentProviderException exception) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(exception.getMessage());
        }
    }

    @PostMapping("/checkout-session/{bookingId}/resume")
    public ResponseEntity<?> resumeCheckout(
            Authentication authentication,
            @PathVariable Long bookingId
    ) {
        try {
            AuthenticatedPrincipal principal = requireUser(authentication);
            return ResponseEntity.ok(stripePaymentService.resumeCheckout(bookingId, principal.getId()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(exception.getMessage());
        } catch (SecurityException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(exception.getMessage());
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(exception.getMessage());
        } catch (StripePaymentService.PaymentProviderException exception) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(exception.getMessage());
        }
    }

    @PostMapping("/webhook")
    public ResponseEntity<String> webhook(
            @RequestBody String payload,
            @RequestHeader(name = "Stripe-Signature", required = false) String signature
    ) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Webhook is not configured");
        }
        if (signature == null || signature.isBlank()) {
            return ResponseEntity.badRequest().body("Missing Stripe signature");
        }

        try {
            Event stripeEvent = Webhook.constructEvent(payload, signature, webhookSecret);
            stripeWebhookService.process(stripeEvent);
            return ResponseEntity.ok("received");
        } catch (SignatureVerificationException exception) {
            return ResponseEntity.badRequest().body("Invalid Stripe signature");
        } catch (RuntimeException exception) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Webhook processing failed");
        }
    }

    private AuthenticatedPrincipal requireUser(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedPrincipal principal)
                || !"USER".equals(principal.getType())) {
            throw new SecurityException("A customer account is required");
        }
        return principal;
    }

    public static class CheckoutRequest {
        @NotNull
        private Long eventId;

        @NotNull
        @Min(1)
        @Max(20)
        private Integer quantity;

        @NotNull
        @Size(min = 1, max = 20)
        private List<@Size(min = 1, max = 12) String> selectedSeats;

        public Long getEventId() { return eventId; }
        public void setEventId(Long eventId) { this.eventId = eventId; }
        public Integer getQuantity() { return quantity; }
        public void setQuantity(Integer quantity) { this.quantity = quantity; }
        public List<String> getSelectedSeats() { return selectedSeats; }
        public void setSelectedSeats(List<String> selectedSeats) { this.selectedSeats = selectedSeats; }
    }
}
