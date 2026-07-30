-- EventHub's canonical MySQL 8 schema for a new database.
--
-- This migration intentionally does not use IF NOT EXISTS. Flyway must fail
-- closed when it is pointed at an unmanaged, non-empty schema; see the
-- deployment guide for the reviewed side-by-side legacy-data upgrade path.

CREATE TABLE admins (
    id BIGINT NOT NULL AUTO_INCREMENT,
    bootstrap_marker VARCHAR(32),
    password VARCHAR(72) NOT NULL,
    first_name VARCHAR(100) NOT NULL,
    last_name VARCHAR(100) NOT NULL,
    email VARCHAR(320) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_admin_bootstrap_marker UNIQUE (bootstrap_marker),
    CONSTRAINT uk_admin_email UNIQUE (email)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    gender VARCHAR(30) NOT NULL,
    phone VARCHAR(30) NOT NULL,
    password VARCHAR(72) NOT NULL,
    first_name VARCHAR(100) NOT NULL,
    last_name VARCHAR(100) NOT NULL,
    nickname VARCHAR(100) NOT NULL,
    email VARCHAR(320) NOT NULL,
    approval_status VARCHAR(255),
    PRIMARY KEY (id),
    CONSTRAINT uk_user_email UNIQUE (email)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE hosts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    date_of_birth DATE NOT NULL,
    mobile_number VARCHAR(30) NOT NULL,
    password VARCHAR(72) NOT NULL,
    event_category VARCHAR(100) NOT NULL,
    first_name VARCHAR(100) NOT NULL,
    last_name VARCHAR(100) NOT NULL,
    email VARCHAR(320) NOT NULL,
    approval_status VARCHAR(255),
    PRIMARY KEY (id),
    CONSTRAINT uk_host_email UNIQUE (email)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE event (
    id BIGINT NOT NULL AUTO_INCREMENT,
    host_id BIGINT,
    date DATE NOT NULL,
    ticket_price FLOAT(53),
    ticket_quantity INTEGER,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    version BIGINT,
    approval_status VARCHAR(255),
    category VARCHAR(100) NOT NULL,
    description VARCHAR(5000),
    image_url VARCHAR(2048),
    location VARCHAR(500) NOT NULL,
    status VARCHAR(255),
    title VARCHAR(160) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_event_host
        FOREIGN KEY (host_id) REFERENCES hosts (id)
        ON UPDATE RESTRICT ON DELETE RESTRICT,
    INDEX idx_event_host (host_id),
    INDEX idx_event_status (status),
    INDEX idx_event_public_listing (approval_status, status, date)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE auth_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    token_hash VARCHAR(64) NOT NULL,
    principal_type VARCHAR(16) NOT NULL,
    principal_id BIGINT NOT NULL,
    email VARCHAR(320) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_auth_session_token_hash UNIQUE (token_hash),
    INDEX idx_auth_session_expiry (expires_at),
    INDEX idx_auth_session_revoked (revoked_at),
    INDEX idx_auth_session_principal (principal_type, principal_id)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE mfa_challenges (
    id VARCHAR(255) NOT NULL,
    principal_type VARCHAR(255),
    principal_id BIGINT,
    email VARCHAR(255),
    code_hash VARCHAR(255),
    expires_at DATETIME(6),
    consumed BIT NOT NULL,
    failed_attempts INTEGER NOT NULL,
    created_at DATETIME(6),
    version BIGINT NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_mfa_active_principal (principal_type, principal_id, consumed),
    INDEX idx_mfa_principal_created (principal_type, principal_id, created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE booking (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    quantity INTEGER,
    seat_numbers VARCHAR(1000),
    total_price FLOAT(53),
    unit_price FLOAT(53),
    reference VARCHAR(36) NOT NULL,
    client_request_id VARCHAR(80) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    payment_amount_minor BIGINT,
    stripe_checkout_session_id VARCHAR(80),
    stripe_checkout_url VARCHAR(2048),
    stripe_payment_intent_id VARCHAR(80),
    stripe_refund_id VARCHAR(80),
    payment_status VARCHAR(255),
    payment_expires_at DATETIME(6),
    inventory_released BIT NOT NULL,
    created_at DATETIME(6),
    status VARCHAR(255),
    refund_status VARCHAR(255),
    refund_amount FLOAT(53),
    cancellation_reason VARCHAR(255),
    notification_message VARCHAR(255),
    cancelled_at DATETIME(6),
    refunded_at DATETIME(6),
    version BIGINT,
    PRIMARY KEY (id),
    CONSTRAINT uk_booking_checkout_session UNIQUE (stripe_checkout_session_id),
    CONSTRAINT uk_booking_user_request UNIQUE (user_id, client_request_id),
    CONSTRAINT uk_booking_reference UNIQUE (reference),
    CONSTRAINT fk_booking_event
        FOREIGN KEY (event_id) REFERENCES event (id)
        ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_booking_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON UPDATE RESTRICT ON DELETE RESTRICT,
    INDEX idx_booking_event_status (event_id, status),
    INDEX idx_booking_user_created (user_id, created_at),
    INDEX idx_booking_payment_expiry (status, payment_expires_at),
    INDEX idx_booking_payment_intent (stripe_payment_intent_id)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE review (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    rating INTEGER,
    comment VARCHAR(1500),
    host_reply VARCHAR(1500),
    created_at DATETIME(6),
    replied_at DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_review_event_user UNIQUE (event_id, user_id),
    CONSTRAINT fk_review_event
        FOREIGN KEY (event_id) REFERENCES event (id)
        ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_review_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON UPDATE RESTRICT ON DELETE RESTRICT,
    INDEX idx_review_event_created (event_id, created_at),
    INDEX idx_review_created (created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

CREATE TABLE stripe_webhook_events (
    id VARCHAR(80) NOT NULL,
    type VARCHAR(100) NOT NULL,
    processed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_stripe_webhook_processed (processed_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
