package com.gateway.admin;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * The headline figures for a group of requests. Costs are notional micro-dollars (real spend on the free tiers is
 * always zero). Latency figures cover requests that were not cache hits and are null when there were none; the
 * percentiles are histogram estimates, accurate to the width of their bucket.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record Kpis(
        long requests,
        long errors,
        double errorRate,
        long cacheHits,
        double cacheHitRate,
        long fallbacks,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        long notionalCostMicros,
        long savedTokens,
        long savedCostMicros,
        Double avgLatencyMs,
        Double p50LatencyMs,
        Double p95LatencyMs,
        Double p99LatencyMs) {

    static Kpis of(Aggregate a) {
        return new Kpis(a.requests(), a.errors(), a.errorRate(), a.cacheHits(), a.cacheHitRate(), a.fallbacks(),
                a.promptTokens(), a.completionTokens(), a.totalTokens(), a.notionalCostMicros(), a.savedTokens(),
                a.savedCostMicros(), a.avgLatencyMs(), a.latencyPercentileMs(0.50), a.latencyPercentileMs(0.95),
                a.latencyPercentileMs(0.99));
    }
}
