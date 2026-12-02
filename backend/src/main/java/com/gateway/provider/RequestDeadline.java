package com.gateway.provider;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * The time by which one gateway request must be answered. Routing sets it for the whole request, and the retry
 * loop in the provider layer reads it, so retries and fallbacks share one time budget. A scoped value carries it
 * so the {@link ProviderClient} interface stays the same for every provider.
 */
public final class RequestDeadline {

    private static final ScopedValue<Instant> DEADLINE = ScopedValue.newInstance();

    private RequestDeadline() {
    }

    public static <T> T runBefore(Instant deadline, Supplier<T> work) {
        return ScopedValue.where(DEADLINE, deadline).call(work::get);
    }

    /** True when there is no deadline, or when waiting {@code delay} still ends before it. */
    public static boolean allowsWaiting(Duration delay) {
        return !DEADLINE.isBound() || Instant.now().plus(delay).isBefore(DEADLINE.get());
    }

    public static boolean hasPassed() {
        return DEADLINE.isBound() && !Instant.now().isBefore(DEADLINE.get());
    }
}
