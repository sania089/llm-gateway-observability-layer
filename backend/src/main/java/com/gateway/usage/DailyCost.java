package com.gateway.usage;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Usage of one API key and model on one UTC day. {@code requests} includes cache hits; {@code totalTokens}
 * counts only what reached a provider, and the {@code saved} figures what cache hits avoided.
 * {@code unpricedRequests} counts requests whose price is unknown and therefore missing from the amounts.
 */
public record DailyCost(
        LocalDate day,
        UUID apiKeyId,
        String model,
        long requests,
        long totalTokens,
        long notionalCostMicros,
        long unpricedRequests,
        long cacheHits,
        long savedTokens,
        long savedCostMicros) {
}
