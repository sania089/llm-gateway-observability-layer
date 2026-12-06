package com.gateway.cost;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.Instant;

/** One row of the price table as the admin API shows it. Prices are micro-dollars per million tokens. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PricingEntry(String provider, String model, long inputMicrosPerMillion, long outputMicrosPerMillion,
                           Instant effectiveFrom, boolean freeTier) {
}
