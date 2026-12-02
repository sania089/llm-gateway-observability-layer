package com.gateway.metrics;

import com.gateway.routing.RoutingProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The gateway's traffic meters. Model names come from clients, so a model gets its own tag value only if it is in
 * the routing configuration or a provider has answered for it; anything else is "other". API keys are tagged by
 * id (never by owner) and only on counters, so they do not multiply the latency histogram.
 */
@Component
public class GatewayMetrics {

    private static final String NO_PROVIDER = "none";
    private static final Duration[] LATENCY_BUCKETS = buckets(50, 100, 250, 500, 1_000, 2_500, 5_000, 10_000,
            30_000, 60_000);

    private final MeterRegistry registry;
    private final BoundedTagValues models;
    private final BoundedTagValues keys;

    public GatewayMetrics(MeterRegistry registry, MetricsProperties properties, RoutingProperties routing) {
        this.registry = registry;
        this.models = new BoundedTagValues(properties.maxModelTags(),
                routing.models().stream().map(RoutingProperties.Model::name).toList());
        this.keys = new BoundedTagValues(properties.maxKeyTags(), List.of());
    }

    /** Counts a finished request, its latency and the tokens it used at a provider. */
    public void request(RequestSample sample) {
        boolean answered = sample.status() == HttpStatus.OK.value();
        String model = answered ? models.admit(sample.model()) : models.known(sample.model());
        String provider = providerTag(sample.provider());
        String key = keyTag(sample.keyId());
        String cache = sample.cacheHit() ? "hit" : "miss";
        registry.counter("gateway.requests", "model", model, "provider", provider, "key", key,
                "status", Integer.toString(sample.status()), "cache", cache).increment();
        Timer.builder("gateway.request.latency")
                .tags("model", model, "provider", provider, "cache", cache, "outcome", outcome(sample.status()))
                .serviceLevelObjectives(LATENCY_BUCKETS)
                .register(registry)
                .record(sample.latency());
        // A cached answer used no tokens at any provider.
        if (!sample.cacheHit()) {
            tokens(model, provider, key, "prompt", sample.promptTokens());
            tokens(model, provider, key, "completion", sample.completionTokens());
        }
    }

    /** Notional cost in micro-dollars: spent at a provider, or saved by the cache. Null means unpriced. */
    public void cost(UUID keyId, String model, String provider, Long spentMicros, Long savedMicros) {
        cost("spent", keyId, model, provider, spentMicros);
        cost("saved", keyId, model, provider, savedMicros);
    }

    /** A call moved off {@code model} because of {@code reason}. */
    public void fallback(UUID keyId, String model, String provider, String reason) {
        registry.counter("gateway.routing.fallbacks", "model", models.known(model),
                "provider", providerTag(provider), "key", keyTag(keyId), "reason", reason).increment();
    }

    /** A request refused by one of the key's own limits. */
    public void rateLimitRejection(UUID keyId, String limit) {
        registry.counter("gateway.ratelimit.rejections", "key", keyTag(keyId), "limit", limit).increment();
    }

    private void tokens(String model, String provider, String key, String type, Integer count) {
        if (count != null && count > 0) {
            registry.counter("gateway.tokens", "model", model, "provider", provider, "key", key, "type", type)
                    .increment(count);
        }
    }

    private void cost(String kind, UUID keyId, String model, String provider, Long micros) {
        if (micros != null && micros > 0) {
            registry.counter("gateway.cost.micros", "model", models.known(model),
                    "provider", providerTag(provider), "key", keyTag(keyId), "kind", kind).increment(micros);
        }
    }

    private String keyTag(UUID keyId) {
        return keys.admit(keyId.toString());
    }

    private static String providerTag(String provider) {
        return provider == null ? NO_PROVIDER : provider;
    }

    private static String outcome(int status) {
        if (status >= 500) {
            return "server_error";
        }
        return status >= 400 ? "client_error" : "success";
    }

    private static Duration[] buckets(long... millis) {
        var buckets = new Duration[millis.length];
        for (int i = 0; i < millis.length; i++) {
            buckets[i] = Duration.ofMillis(millis[i]);
        }
        return buckets;
    }
}
