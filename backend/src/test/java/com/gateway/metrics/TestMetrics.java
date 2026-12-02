package com.gateway.metrics;

import com.gateway.routing.RoutingProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;

/** Gateway meters on a test registry, with default tag caps and no configured models. */
public final class TestMetrics {

    private TestMetrics() {
    }

    public static GatewayMetrics on(MeterRegistry registry) {
        return new GatewayMetrics(registry, new MetricsProperties(50, 100),
                new RoutingProperties(Duration.ofMinutes(1), List.of()));
    }
}
