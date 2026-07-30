package com.sihe.emsbackend.exception;

public class MfaRateLimitException extends RuntimeException {

    private final long retryAfterSeconds;

    public MfaRateLimitException(long retryAfterSeconds) {
        super("Please wait before requesting another verification code");
        this.retryAfterSeconds = Math.max(retryAfterSeconds, 1);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
