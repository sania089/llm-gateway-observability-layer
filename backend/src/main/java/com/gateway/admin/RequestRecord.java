package com.gateway.admin;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.Instant;
import java.util.UUID;

/** One logged request as the dashboard shows it. Never carries prompt or completion text; none is stored. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record RequestRecord(
        long id,
        Instant createdAt,
        UUID apiKeyId,
        String keyOwner,
        String keyPrefix,
        String requestedModel,
        String model,
        String provider,
        int status,
        int latencyMs,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        boolean tokensEstimated,
        boolean cacheHit,
        boolean fallbackUsed,
        String errorCode,
        String promptName,
        Integer promptVersion,
        Long notionalCostMicros,
        Long savedCostMicros) {
}
