// src/main/java/com/sihe/emsbackend/model/Booking.java
package com.sihe.emsbackend.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

@Entity
@Table(
        name = "booking",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_booking_checkout_session", columnNames = "stripe_checkout_session_id"),
                @UniqueConstraint(name = "uk_booking_user_request", columnNames = {"user_id", "client_request_id"}),
                @UniqueConstraint(name = "uk_booking_reference", columnNames = "reference")
        },
        indexes = {
                @Index(name = "idx_booking_event_status", columnList = "event_id,status"),
                @Index(name = "idx_booking_user_created", columnList = "user_id,created_at"),
                @Index(name = "idx_booking_payment_expiry", columnList = "status,payment_expires_at")
        }
)
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @ManyToOne
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    private Integer quantity;
    @Column(length = 1000)
    private String seatNumbers;

    private Double totalPrice;
    private Double unitPrice;

    @Column(nullable = false, length = 36, updatable = false)
    private String reference;

    @Column(name = "client_request_id", nullable = false, length = 80, updatable = false)
    private String clientRequestId;

    @Column(nullable = false, length = 3)
    private String currency;

    private Long paymentAmountMinor;

    @Column(name = "stripe_checkout_session_id", length = 80)
    private String stripeCheckoutSessionId;

    @Column(length = 2048)
    private String stripeCheckoutUrl;

    @Column(length = 80)
    private String stripePaymentIntentId;

    @Column(length = 80)
    private String stripeRefundId;

    private String paymentStatus;
    private LocalDateTime paymentExpiresAt;
    private boolean inventoryReleased;

    private LocalDateTime createdAt;
    private String status;
    private String refundStatus;
    private Double refundAmount;
    private String cancellationReason;
    private String notificationMessage;
    private LocalDateTime cancelledAt;
    private LocalDateTime refundedAt;

    @Version
    private Long version;

    @PrePersist
    public void onCreate() {
        createdAt = LocalDateTime.now(ZoneOffset.UTC);
        if (reference == null || reference.isBlank()) {
            reference = java.util.UUID.randomUUID().toString();
        }
        if (status == null || status.isBlank()) {
            status = "PENDING_PAYMENT";
        }
        if (refundStatus == null || refundStatus.isBlank()) {
            refundStatus = "NOT_REQUIRED";
        }
        if (paymentStatus == null || paymentStatus.isBlank()) {
            paymentStatus = "PENDING";
        }
        if (currency == null || currency.isBlank()) {
            currency = "AUD";
        }
    }

    // Getters and setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Event getEvent() { return event; }
    public void setEvent(Event event) { this.event = event; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }

    public String getSeatNumbers() { return seatNumbers; }
    public void setSeatNumbers(String seatNumbers) { this.seatNumbers = seatNumbers; }

    @Transient
    public List<String> getSeatNumberList() {
        if (seatNumbers == null || seatNumbers.isBlank()) {
            return Collections.emptyList();
        }

        return Arrays.stream(seatNumbers.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .collect(Collectors.toList());
    }

    public Double getTotalPrice() { return totalPrice; }
    public void setTotalPrice(Double totalPrice) { this.totalPrice = totalPrice; }

    public Double getUnitPrice() { return unitPrice; }
    public void setUnitPrice(Double unitPrice) { this.unitPrice = unitPrice; }

    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }

    public String getClientRequestId() { return clientRequestId; }
    public void setClientRequestId(String clientRequestId) { this.clientRequestId = clientRequestId; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public Long getPaymentAmountMinor() { return paymentAmountMinor; }
    public void setPaymentAmountMinor(Long paymentAmountMinor) { this.paymentAmountMinor = paymentAmountMinor; }

    public String getStripeCheckoutSessionId() { return stripeCheckoutSessionId; }
    public void setStripeCheckoutSessionId(String stripeCheckoutSessionId) { this.stripeCheckoutSessionId = stripeCheckoutSessionId; }

    public String getStripeCheckoutUrl() { return stripeCheckoutUrl; }
    public void setStripeCheckoutUrl(String stripeCheckoutUrl) { this.stripeCheckoutUrl = stripeCheckoutUrl; }

    public String getStripePaymentIntentId() { return stripePaymentIntentId; }
    public void setStripePaymentIntentId(String stripePaymentIntentId) { this.stripePaymentIntentId = stripePaymentIntentId; }

    public String getStripeRefundId() { return stripeRefundId; }
    public void setStripeRefundId(String stripeRefundId) { this.stripeRefundId = stripeRefundId; }

    public String getPaymentStatus() { return paymentStatus; }
    public void setPaymentStatus(String paymentStatus) { this.paymentStatus = paymentStatus; }

    public LocalDateTime getPaymentExpiresAt() { return paymentExpiresAt; }
    public void setPaymentExpiresAt(LocalDateTime paymentExpiresAt) { this.paymentExpiresAt = paymentExpiresAt; }

    public boolean isInventoryReleased() { return inventoryReleased; }
    public void setInventoryReleased(boolean inventoryReleased) { this.inventoryReleased = inventoryReleased; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getRefundStatus() { return refundStatus; }
    public void setRefundStatus(String refundStatus) { this.refundStatus = refundStatus; }

    public Double getRefundAmount() { return refundAmount; }
    public void setRefundAmount(Double refundAmount) { this.refundAmount = refundAmount; }

    public String getCancellationReason() { return cancellationReason; }
    public void setCancellationReason(String cancellationReason) { this.cancellationReason = cancellationReason; }

    public String getNotificationMessage() { return notificationMessage; }
    public void setNotificationMessage(String notificationMessage) { this.notificationMessage = notificationMessage; }

    public LocalDateTime getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(LocalDateTime cancelledAt) { this.cancelledAt = cancelledAt; }

    public LocalDateTime getRefundedAt() { return refundedAt; }
    public void setRefundedAt(LocalDateTime refundedAt) { this.refundedAt = refundedAt; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
