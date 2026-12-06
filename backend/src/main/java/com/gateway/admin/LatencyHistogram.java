package com.gateway.admin;

import java.util.stream.IntStream;

/**
 * Fixed latency buckets, so percentiles can be estimated from summed counts. Bucket {@code i} holds latencies in
 * {@code (BOUNDS_MS[i-1], BOUNDS_MS[i]]}; the last bucket is everything above the final bound. The estimate
 * interpolates inside a bucket, so it is only as precise as the bucket is wide.
 */
final class LatencyHistogram {

    static final int[] BOUNDS_MS = {10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000, 30000, 60000};
    static final int BUCKETS = BOUNDS_MS.length + 1;

    private LatencyHistogram() {
    }

    static String column(int bucket) {
        return "lat_b%02d".formatted(bucket);
    }

    /** SQL predicate selecting the rows that fall in the bucket. */
    static String predicate(int bucket, String latencyColumn) {
        if (bucket == 0) {
            return "%s <= %d".formatted(latencyColumn, BOUNDS_MS[0]);
        }
        if (bucket == BUCKETS - 1) {
            return "%s > %d".formatted(latencyColumn, BOUNDS_MS[bucket - 1]);
        }
        return "%s > %d AND %s <= %d".formatted(latencyColumn, BOUNDS_MS[bucket - 1], latencyColumn, BOUNDS_MS[bucket]);
    }

    /** Comma-separated {@code lat_bNN} column names, in bucket order. */
    static String columns() {
        return String.join(", ", IntStream.range(0, BUCKETS).mapToObj(LatencyHistogram::column).toList());
    }

    /** The p-th percentile (0 &lt; p &le; 1) in milliseconds, or null when there are no samples. */
    static Double percentile(long[] counts, double p) {
        long total = 0;
        for (long count : counts) {
            total += count;
        }
        if (total == 0) {
            return null;
        }
        double rank = p * total;
        long seen = 0;
        for (int bucket = 0; bucket < counts.length; bucket++) {
            if (counts[bucket] > 0 && seen + counts[bucket] >= rank) {
                double lower = bucket == 0 ? 0 : BOUNDS_MS[bucket - 1];
                if (bucket == BUCKETS - 1) {
                    return lower; // unbounded above: report the bound rather than invent a value
                }
                return lower + (BOUNDS_MS[bucket] - lower) * (rank - seen) / counts[bucket];
            }
            seen += counts[bucket];
        }
        return (double) BOUNDS_MS[BOUNDS_MS.length - 1];
    }
}
