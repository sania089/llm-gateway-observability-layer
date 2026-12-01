package com.gateway.cache;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * defaultTtl applies to API keys without their own TTL (zero turns caching off for them).
 * maxEntryChars bounds one cached entry; larger responses are served but not stored.
 */
@Validated
@ConfigurationProperties("gateway.cache")
public record CacheProperties(boolean enabled, @NotNull Duration defaultTtl, @Min(1) int maxEntryChars) {
}
