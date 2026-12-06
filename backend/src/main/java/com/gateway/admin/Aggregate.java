package com.gateway.admin;

/**
 * Summed traffic for one group (a time bucket, model, key, provider or prompt). Tokens and cost cover real
 * provider calls; what cache hits avoided is in the saved fields. Latency covers non-cache-hit requests.
 */
record Aggregate(
        String group,
        long requests,
        long errors,
        long cacheHits,
        long fallbacks,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        long notionalCostMicros,
        long savedTokens,
        long savedCostMicros,
        long latencyRequests,
        long latencySumMs,
        long[] latencyBuckets) {

    static Aggregate empty(String group) {
        return new Aggregate(group, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new long[LatencyHistogram.BUCKETS]);
    }

    double errorRate() {
        return requests == 0 ? 0 : (double) errors / requests;
    }

    double cacheHitRate() {
        return requests == 0 ? 0 : (double) cacheHits / requests;
    }

    Double avgLatencyMs() {
        return latencyRequests == 0 ? null : (double) latencySumMs / latencyRequests;
    }

    Double latencyPercentileMs(double p) {
        return LatencyHistogram.percentile(latencyBuckets, p);
    }
}
