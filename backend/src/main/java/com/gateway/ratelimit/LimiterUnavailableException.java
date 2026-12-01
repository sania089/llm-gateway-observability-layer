package com.gateway.ratelimit;

/** Redis could not be reached, so a limit could neither be checked nor updated. */
class LimiterUnavailableException extends RuntimeException {

    LimiterUnavailableException(Throwable cause) {
        super("Rate limiter state is unavailable", cause);
    }
}
