package com.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class LatencyHistogramTest {

    @Test
    void hasNoPercentileWithoutSamples() {
        assertThat(LatencyHistogram.percentile(new long[LatencyHistogram.BUCKETS], 0.95)).isNull();
    }

    @Test
    void interpolatesInsideTheBucketHoldingTheRank() {
        long[] counts = new long[LatencyHistogram.BUCKETS];
        counts[3] = 100; // (50, 100] ms

        assertThat(LatencyHistogram.percentile(counts, 0.5)).isCloseTo(75.0, within(0.001));
        assertThat(LatencyHistogram.percentile(counts, 1.0)).isCloseTo(100.0, within(0.001));
    }

    @Test
    void picksTheBucketWhereTheCumulativeCountCrossesTheRank() {
        long[] counts = new long[LatencyHistogram.BUCKETS];
        counts[0] = 90; // up to 10 ms
        counts[6] = 10; // (500, 1000] ms

        assertThat(LatencyHistogram.percentile(counts, 0.5)).isLessThanOrEqualTo(10.0);
        assertThat(LatencyHistogram.percentile(counts, 0.99)).isBetween(500.0, 1000.0);
    }

    @Test
    void reportsTheLastBoundForTheUnboundedBucket() {
        long[] counts = new long[LatencyHistogram.BUCKETS];
        counts[LatencyHistogram.BUCKETS - 1] = 5;

        assertThat(LatencyHistogram.percentile(counts, 0.99)).isEqualTo(60_000.0);
    }

    @Test
    void bucketPredicatesPartitionTheLatencyAxis() {
        assertThat(LatencyHistogram.predicate(0, "l")).isEqualTo("l <= 10");
        assertThat(LatencyHistogram.predicate(1, "l")).isEqualTo("l > 10 AND l <= 25");
        assertThat(LatencyHistogram.predicate(LatencyHistogram.BUCKETS - 1, "l")).isEqualTo("l > 60000");
        assertThat(LatencyHistogram.columns()).startsWith("lat_b00, lat_b01").endsWith("lat_b12");
    }
}
