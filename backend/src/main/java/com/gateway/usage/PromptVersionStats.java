package com.gateway.usage;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * How one prompt version performed. {@code errors} are responses of 400 and above, except a client closing the
 * connection. The averages cover successful calls that reached a provider, so cache hits do not flatter a version;
 * each is null when there is no such call (or, for cost, none with a priced model).
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PromptVersionStats(int version, long requests, long errors, double errorRate, long cacheHits,
                                 Double avgLatencyMs, Double avgCostMicros, Double avgTotalTokens) {
}
