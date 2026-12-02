package com.gateway.metrics;

import java.time.Duration;
import java.util.UUID;

/** One finished request as the meters see it. {@code provider} and the token counts may be null. */
public record RequestSample(UUID keyId, String model, String provider, int status, boolean cacheHit,
                            Duration latency, Integer promptTokens, Integer completionTokens) {
}
