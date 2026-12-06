package com.gateway.provider.compat;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Counts what each provider's free-tier quota has been charged, per minute and per day, in Redis so that all
 * gateway instances share one view. It only observes (the throttle does the enforcing), so it fails open:
 * a Redis problem is counted and logged but never fails a request.
 *
 * <p>Windows are fixed calendar buckets, an approximation of the provider's own accounting. The day starts at
 * midnight in the provider's {@code resetZone}.
 */
@Component
public class ProviderQuotaTracker {

    private static final Logger log = LoggerFactory.getLogger(ProviderQuotaTracker.class);
    private static final String KEY_PREFIX = "gw:v1:quota:";
    private static final Duration MINUTE_TTL = Duration.ofMinutes(2);
    private static final Duration DAY_TTL = Duration.ofHours(48);

    /** Increments both counters and sets their expiry atomically, so no counter can outlive its window. */
    private static final RedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            redis.call('INCRBY', KEYS[1], ARGV[1])
            redis.call('EXPIRE', KEYS[1], ARGV[2])
            redis.call('INCRBY', KEYS[2], ARGV[1])
            redis.call('EXPIRE', KEYS[2], ARGV[3])
            return 1""", Long.class);

    private enum Resource {
        REQUESTS, TOKENS;

        String label() {
            return name().toLowerCase();
        }
    }

    private enum Window {
        MINUTE, DAY;

        String label() {
            return name().toLowerCase();
        }
    }

    private final StringRedisTemplate redis;
    private final ProvidersProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    @Autowired
    ProviderQuotaTracker(StringRedisTemplate redis, ProvidersProperties properties, MeterRegistry meterRegistry) {
        this(redis, properties, meterRegistry, Clock.systemUTC());
    }

    ProviderQuotaTracker(StringRedisTemplate redis, ProvidersProperties properties, MeterRegistry meterRegistry,
                         Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        properties.providers().forEach(this::registerGauges);
    }

    /** Call once per upstream attempt: retries are charged against the quota too. */
    public void recordRequest(String provider) {
        increment(provider, Resource.REQUESTS, 1);
    }

    public void recordTokens(String provider, long tokens) {
        if (tokens > 0) {
            increment(provider, Resource.TOKENS, tokens);
        }
    }

    private void increment(String provider, Resource resource, long amount) {
        try {
            redis.execute(INCREMENT,
                    List.of(key(provider, resource, Window.MINUTE), key(provider, resource, Window.DAY)),
                    Long.toString(amount),
                    Long.toString(MINUTE_TTL.toSeconds()),
                    Long.toString(DAY_TTL.toSeconds()));
        } catch (DataAccessException ex) {
            meterRegistry.counter("gateway.provider.quota.errors", "provider", provider).increment();
            log.warn("Could not record {} quota usage for {}: {}", resource.label(), provider, ex.getMessage());
        }
    }

    /** One configured limit and how much of it is left; {@code remaining} is null while Redis is unreachable. */
    public record QuotaStatus(String resource, String window, long limit, Long remaining) {
    }

    /** Every limit configured for the provider, with what is left of it now. Empty for an unknown provider. */
    public List<QuotaStatus> status(String provider) {
        var config = properties.providers().get(provider);
        if (config == null) {
            return List.of();
        }
        var statuses = new ArrayList<QuotaStatus>();
        addStatus(statuses, provider, Resource.REQUESTS, Window.MINUTE, config.requestsPerMinute());
        addStatus(statuses, provider, Resource.REQUESTS, Window.DAY, config.quota().requestsPerDay());
        addStatus(statuses, provider, Resource.TOKENS, Window.MINUTE, config.quota().tokensPerMinute());
        addStatus(statuses, provider, Resource.TOKENS, Window.DAY, config.quota().tokensPerDay());
        return statuses;
    }

    private void addStatus(List<QuotaStatus> statuses, String provider, Resource resource, Window window,
                           long limit) {
        if (limit > 0) {
            double remaining = remaining(provider, resource, window, limit);
            statuses.add(new QuotaStatus(resource.label(), window.label(), limit,
                    Double.isNaN(remaining) ? null : (long) remaining));
        }
    }

    /** A gauge exists only where a limit is configured; without one there is no "remaining" to report. */
    private void registerGauges(String provider, ProviderProperties config) {
        registerGauge(provider, Resource.REQUESTS, Window.MINUTE, config.requestsPerMinute());
        registerGauge(provider, Resource.REQUESTS, Window.DAY, config.quota().requestsPerDay());
        registerGauge(provider, Resource.TOKENS, Window.MINUTE, config.quota().tokensPerMinute());
        registerGauge(provider, Resource.TOKENS, Window.DAY, config.quota().tokensPerDay());
    }

    private void registerGauge(String provider, Resource resource, Window window, long limit) {
        if (limit <= 0) {
            return;
        }
        Gauge.builder("gateway.provider.quota.remaining", () -> remaining(provider, resource, window, limit))
                .tag("provider", provider)
                .tag("resource", resource.label())
                .tag("window", window.label())
                .register(meterRegistry);
    }

    /** NaN means "unknown": reporting the full limit while Redis is down would be misleading. */
    private double remaining(String provider, Resource resource, Window window, long limit) {
        try {
            String used = redis.opsForValue().get(key(provider, resource, window));
            return Math.max(0, limit - (used == null ? 0 : Long.parseLong(used)));
        } catch (DataAccessException ex) {
            return Double.NaN;
        }
    }

    private String key(String provider, Resource resource, Window window) {
        var now = clock.instant();
        String bucket = window == Window.MINUTE
                ? Long.toString(now.getEpochSecond() / 60)
                : LocalDate.ofInstant(now, resetZone(provider)).toString();
        return KEY_PREFIX + provider + ":" + resource.label() + ":" + window.label() + ":" + bucket;
    }

    private ZoneId resetZone(String provider) {
        return properties.providers().get(provider).quota().resetZone();
    }
}
