package com.gateway.ratelimit;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * defaultProviderSharePercent is the most of a provider's daily free-tier quota that a key without its own
 * share may use (100 = no restriction). onRedisError decides what happens when limits cannot be checked:
 * REJECT answers 503 (fail safe), ALLOW lets the request through unlimited.
 */
@Validated
@ConfigurationProperties("gateway.rate-limit")
public record RateLimitProperties(
        @Min(1) @Max(100) int defaultProviderSharePercent, @NotNull RedisErrorPolicy onRedisError) {

    public enum RedisErrorPolicy {
        REJECT, ALLOW
    }
}
