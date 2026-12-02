package com.gateway.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.gateway.routing.RoutingProperties;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GatewayMetricsTest {

    private static final UUID KEY = UUID.randomUUID();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final GatewayMetrics metrics = new GatewayMetrics(registry, new MetricsProperties(2, 1),
            new RoutingProperties(Duration.ofMinutes(1),
                    List.of(new RoutingProperties.Model("configured", null, List.of()))));

    private static RequestSample sample(UUID key, String model, int status, boolean cacheHit) {
        return new RequestSample(key, model, "groq", status, cacheHit, Duration.ofMillis(200), 10, 5);
    }

    private double requests(String tag, String value) {
        return registry.find("gateway.requests").tag(tag, value).counters().stream()
                .mapToDouble(counter -> counter.count()).sum();
    }

    @Test
    void countsARequestWithItsLatencyAndTokens() {
        metrics.request(sample(KEY, "configured", 200, false));

        assertThat(registry.get("gateway.requests").tag("model", "configured").tag("provider", "groq")
                .tag("key", KEY.toString()).tag("status", "200").tag("cache", "miss").counter().count()).isEqualTo(1);
        assertThat(registry.get("gateway.request.latency").tag("outcome", "success").timer()
                .totalTime(TimeUnit.MILLISECONDS)).isEqualTo(200);
        assertThat(registry.get("gateway.tokens").tag("type", "prompt").counter().count()).isEqualTo(10);
        assertThat(registry.get("gateway.tokens").tag("type", "completion").counter().count()).isEqualTo(5);
    }

    @Test
    void countsNoTokensForACacheHit() {
        metrics.request(sample(KEY, "configured", 200, true));

        assertThat(requests("cache", "hit")).isEqualTo(1);
        assertThat(registry.find("gateway.tokens").counter()).isNull();
    }

    @Test
    void reportsAModelNoProviderHasAnsweredForAsOther() {
        metrics.request(sample(KEY, "made-up-by-a-client", 404, false));

        assertThat(requests("model", "other")).isEqualTo(1);
        assertThat(registry.get("gateway.request.latency").tag("outcome", "client_error").timer().count())
                .isEqualTo(1);
    }

    @Test
    void keepsTheModelTagOfAnAnsweredModelOnLaterFailures() {
        metrics.request(sample(KEY, "answered", 200, false));
        metrics.request(sample(KEY, "answered", 502, false));

        assertThat(requests("model", "answered")).isEqualTo(2);
    }

    @Test
    void capsTheNumberOfModelAndKeyTagValues() {
        var laterKey = UUID.randomUUID();

        metrics.request(sample(KEY, "second", 200, false));
        metrics.request(sample(laterKey, "third", 200, false));

        assertThat(requests("model", "second")).isEqualTo(1);
        assertThat(requests("model", "other")).isEqualTo(1);
        assertThat(requests("key", KEY.toString())).isEqualTo(1);
        assertThat(requests("key", "other")).isEqualTo(1);
    }

    @Test
    void separatesSpentFromSavedCostAndSkipsWhatIsUnpriced() {
        metrics.cost(KEY, "configured", "groq", 1_500L, 0L);
        metrics.cost(KEY, "configured", "groq", 0L, 700L);
        metrics.cost(KEY, "configured", "groq", null, 0L);

        assertThat(registry.get("gateway.cost.micros").tag("kind", "spent").counter().count()).isEqualTo(1_500);
        assertThat(registry.get("gateway.cost.micros").tag("kind", "saved").counter().count()).isEqualTo(700);
        assertThat(registry.find("gateway.cost.micros").meters()).extracting(Meter::getId).hasSize(2);
    }
}
