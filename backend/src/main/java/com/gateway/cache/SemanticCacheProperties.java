package com.gateway.cache;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Off by default: every uncached request costs one extra embedding call against {@code provider}'s free quota.
 * A request matches an earlier one of the same API key, model and sampling parameters when the cosine
 * similarity of their embeddings reaches {@code similarityThreshold}. {@code dimensions} shrinks the vectors
 * (0 = the model's default size); {@code maxEntriesPerKey} bounds the vectors compared on each lookup.
 */
@Validated
@ConfigurationProperties("gateway.semantic-cache")
public record SemanticCacheProperties(
        boolean enabled,
        @NotBlank String provider,
        @NotBlank String model,
        @NotNull @DecimalMin("0.5") @DecimalMax("1.0") Double similarityThreshold,
        @Min(1) int maxEntriesPerKey,
        @Min(0) int dimensions,
        @NotNull Duration timeout) {
}
