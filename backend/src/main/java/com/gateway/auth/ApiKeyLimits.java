package com.gateway.auth;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * What one API key may consume. Null means no limit, except {@code providerSharePercent}, where it means the
 * gateway default. Budgets are in notional micro-dollars or tokens, per UTC day and calendar month.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApiKeyLimits(
        @Min(1) Integer requestsPerMinute,
        @Min(1) Integer tokensPerMinute,
        @Min(1) Long dailyBudgetMicros,
        @Min(1) Long monthlyBudgetMicros,
        @Min(1) Long dailyTokenBudget,
        @Min(1) Long monthlyTokenBudget,
        @Min(1) @Max(100) Integer providerSharePercent) {

    public static final ApiKeyLimits NONE = new ApiKeyLimits(null, null, null, null, null, null, null);

    /** A misspelt limit must fail loudly: silently ignoring it would leave the key unlimited. */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown limit: " + name);
    }
}
