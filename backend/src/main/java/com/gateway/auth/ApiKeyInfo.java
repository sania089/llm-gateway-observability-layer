package com.gateway.auth;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.Instant;
import java.util.UUID;

/** What the admin API shows of a key. The raw key and its hash are never part of it. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApiKeyInfo(
        UUID id, String owner, String keyPrefix, String status, Integer cacheTtlSeconds, boolean storePayloads,
        ApiKeyLimits limits, Instant createdAt) {
}
