package com.gateway.admin;

import com.gateway.common.error.GatewayException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.http.HttpStatus;

/** A validated {@code [from, to)} window. */
record DashboardRange(Instant from, Instant to) {

    static final Duration DEFAULT_SPAN = Duration.ofHours(24);

    /** Defaults to the last 24 hours; rejects an empty, inverted or too long window. */
    static DashboardRange resolve(Instant from, Instant to, Duration maxSpan, Instant now) {
        Instant end = Objects.requireNonNullElse(to, now);
        Instant start = Objects.requireNonNullElseGet(from, () -> end.minus(DEFAULT_SPAN));
        if (!start.isBefore(end)) {
            throw invalid("invalid_date_range", "'from' must be before 'to'");
        }
        if (Duration.between(start, end).compareTo(maxSpan) > 0) {
            throw invalid("date_range_too_large", "The range may span at most " + maxSpan.toDays() + " days");
        }
        return new DashboardRange(start, end);
    }

    Duration span() {
        return Duration.between(from, to);
    }

    /** The window of equal length immediately before this one. */
    DashboardRange previous() {
        return new DashboardRange(from.minus(span()), from);
    }

    private static GatewayException invalid(String code, String message) {
        return new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", code, message);
    }
}
