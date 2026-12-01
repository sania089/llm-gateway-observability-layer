package com.gateway.cost;

import java.time.Instant;

/** One row of {@code model_pricing}: the reference price of a model from {@code effectiveFrom} onwards. */
public record ModelPrice(
        String provider,
        String model,
        long inputMicrosPerMillion,
        long outputMicrosPerMillion,
        Instant effectiveFrom) {
}
