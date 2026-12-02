package com.gateway.provider.compat;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * One circuit breaker per provider, all with these settings. The breaker opens when at least
 * {@code failureRatePercent} of the last {@code windowSize} calls failed (once {@code minimumCalls} have been
 * made), stays open for {@code openDuration}, then lets {@code halfOpenCalls} probe calls through.
 */
@Validated
@ConfigurationProperties("gateway.circuit-breaker")
public record CircuitBreakerProperties(
        @Min(1) @Max(100) int failureRatePercent,
        @Min(1) int windowSize,
        @Min(1) int minimumCalls,
        @NotNull Duration openDuration,
        @Min(1) int halfOpenCalls) {
}
