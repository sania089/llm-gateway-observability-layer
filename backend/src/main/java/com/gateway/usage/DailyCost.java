package com.gateway.usage;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Usage of one API key and model on one UTC day. {@code unpricedRequests} counts requests whose cost is
 * unknown and therefore missing from {@code notionalCostMicros}.
 */
public record DailyCost(
        LocalDate day,
        UUID apiKeyId,
        String model,
        long requests,
        long totalTokens,
        long notionalCostMicros,
        long unpricedRequests) {
}
