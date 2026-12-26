package com.skyrocket.kernel.error;

/**
 * 429 {@code TOO_MANY_REQUESTS} : la même demande pourra être refaite dans {@link #retryAfterSeconds()} secondes
 * (en-tête {@code Retry-After} et propriété {@code retryAfterSeconds} du problème).
 */
public class TooManyRequestsException extends BusinessException {

    private final long retryAfterSeconds;

    public TooManyRequestsException(LocalizedMessage detail, long retryAfterSeconds) {
        super(ErrorCode.TOO_MANY_REQUESTS, detail);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    /** Délai d'attente en secondes, au moins 1. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
