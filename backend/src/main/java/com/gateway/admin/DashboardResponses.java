package com.gateway.admin;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.gateway.provider.compat.ProviderQuotaTracker.QuotaStatus;
import java.time.Instant;
import java.util.List;

/** JSON bodies of the dashboard API. */
final class DashboardResponses {

    private DashboardResponses() {
    }

    /** {@code previous} is the window of equal length just before, for trend arrows on the KPI cards. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Summary(Instant from, Instant to, Kpis current, Kpis previous) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record TimePoint(Instant time, @JsonUnwrapped Kpis kpis) {
    }

    /** Every bucket in the range is present, with zeros where nothing happened, so charts have no gaps. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record TimeSeries(Instant from, Instant to, String interval, List<TimePoint> points) {
    }

    /** {@code key} is the id to filter on; {@code label} is for display (a key's owner, otherwise the same). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record BreakdownRow(String key, String label, @JsonUnwrapped Kpis kpis) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Breakdown(String dimension, Instant from, Instant to, List<BreakdownRow> rows) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record CacheStats(Instant from, Instant to, boolean enabled, long defaultTtlSeconds, long requests,
                      long hits, double hitRate, long savedTokens, long savedCostMicros,
                      List<BreakdownRow> byModel) {
    }

    /** failureRate is a percentage and null until the breaker has seen enough calls. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record ProviderHealth(String name, boolean configured, String circuitState, Float failureRate,
                          List<QuotaStatus> quotas, Kpis traffic) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record RequestPage(List<RequestRecord> items, int limit, long offset, boolean hasMore) {
    }
}
