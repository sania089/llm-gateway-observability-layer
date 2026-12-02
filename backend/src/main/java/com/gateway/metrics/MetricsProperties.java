package com.gateway.metrics;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Caps on the distinct values of the metric tags that grow with use; later values are reported as "other". */
@Validated
@ConfigurationProperties("gateway.metrics")
public record MetricsProperties(@Min(1) int maxModelTags, @Min(1) int maxKeyTags) {
}
