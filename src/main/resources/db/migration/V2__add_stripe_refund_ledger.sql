-- Keep one row per provider refund so duplicate and out-of-order webhook
-- deliveries cannot double-count partial refunds on a booking.
CREATE TABLE stripe_refunds (
    refund_id VARCHAR(80) NOT NULL,
    booking_id BIGINT NOT NULL,
    amount_minor BIGINT NOT NULL,
    status VARCHAR(40) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (refund_id),
    CONSTRAINT fk_stripe_refund_booking
        FOREIGN KEY (booking_id) REFERENCES booking (id)
        ON UPDATE RESTRICT ON DELETE RESTRICT,
    INDEX idx_stripe_refund_booking (booking_id),
    INDEX idx_stripe_refund_status (status)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
