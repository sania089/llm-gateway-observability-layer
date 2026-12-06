package com.gateway.provider.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Runs against real Redis; skipped automatically when Docker is unavailable. */
@Testcontainers(disabledWithoutDocker = true)
class ProviderQuotaTrackerTest {

    private static final int REDIS_PORT = 6379;
    /** 07:59 UTC is 23:59 the previous day in Los Angeles. */
    private static final Instant START = Instant.parse("2026-12-02T07:59:00Z");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private Instant now = START;

    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    @BeforeEach
    void connect() {
        connectionFactory = factory(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT));
        redis = new StringRedisTemplate(connectionFactory);
        redis.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
    }

    @AfterEach
    void disconnect() {
        connectionFactory.destroy();
    }

    private static LettuceConnectionFactory factory(String host, int port) {
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
        factory.afterPropertiesSet();
        return factory;
    }

    private ProviderQuotaTracker tracker(StringRedisTemplate template) {
        var gemini = new ProviderProperties("http://x", "k", Duration.ofSeconds(1), Duration.ofSeconds(1),
                List.of("gemini-"), null, null, null, 10, null, null,
                new ProviderProperties.Quota(100, 1_000, 0, ZoneId.of("America/Los_Angeles")));
        return new ProviderQuotaTracker(template, new ProvidersProperties(Map.of("gemini", gemini)), meters, clock);
    }

    private double remaining(String resource, String window) {
        return meters.get("gateway.provider.quota.remaining")
                .tags("provider", "gemini", "resource", resource, "window", window)
                .gauge().value();
    }

    @Test
    void reportsRemainingRequestsAndTokens() {
        var tracker = tracker(redis);

        tracker.recordRequest("gemini");
        tracker.recordRequest("gemini");
        tracker.recordTokens("gemini", 300);

        assertThat(remaining("requests", "minute")).isEqualTo(8);
        assertThat(remaining("requests", "day")).isEqualTo(98);
        assertThat(remaining("tokens", "minute")).isEqualTo(700);
    }

    @Test
    void statusListsEveryConfiguredLimitWithWhatIsLeft() {
        var tracker = tracker(redis);
        tracker.recordRequest("gemini");

        assertThat(tracker.status("gemini")).containsExactly(
                new ProviderQuotaTracker.QuotaStatus("requests", "minute", 10, 9L),
                new ProviderQuotaTracker.QuotaStatus("requests", "day", 100, 99L),
                new ProviderQuotaTracker.QuotaStatus("tokens", "minute", 1000, 1000L));
        assertThat(tracker.status("unknown")).isEmpty();
    }

    @Test
    void statusReportsUnknownRemainingWhenRedisIsUnreachable() {
        var unreachable = factory("localhost", 1);
        try {
            assertThat(tracker(new StringRedisTemplate(unreachable)).status("gemini"))
                    .isNotEmpty().allSatisfy(status -> assertThat(status.remaining()).isNull());
        } finally {
            unreachable.destroy();
        }
    }

    @Test
    void neverReportsLessThanZeroRemaining() {
        tracker(redis).recordTokens("gemini", 5_000);

        assertThat(remaining("tokens", "minute")).isZero();
    }

    @Test
    void hasNoGaugeForAnUnknownLimit() {
        tracker(redis);

        assertThat(meters.find("gateway.provider.quota.remaining")
                .tags("resource", "tokens", "window", "day").gauge()).isNull();
    }

    @Test
    void startsTheDayAtMidnightInTheProvidersZone() {
        var tracker = tracker(redis);
        tracker.recordRequest("gemini");

        now = START.plusSeconds(30);
        assertThat(remaining("requests", "day")).isEqualTo(99);

        now = START.plusSeconds(60);
        assertThat(remaining("requests", "day")).isEqualTo(100);
        assertThat(remaining("requests", "minute")).isEqualTo(10);
    }

    @Test
    void givesEveryCounterAnExpiry() {
        tracker(redis).recordRequest("gemini");

        assertThat(redis.keys("gw:v1:quota:*")).hasSize(2)
                .allSatisfy(key -> assertThat(redis.getExpire(key)).isPositive());
    }

    @Test
    void failsOpenAndReportsUnknownWhenRedisIsUnreachable() {
        var unreachable = factory("localhost", 1);
        var tracker = tracker(new StringRedisTemplate(unreachable));
        try {
            assertThatCode(() -> tracker.recordRequest("gemini")).doesNotThrowAnyException();

            assertThat(meters.get("gateway.provider.quota.errors").counter().count()).isEqualTo(1);
            assertThat(remaining("requests", "minute")).isNaN();
        } finally {
            unreachable.destroy();
        }
    }
}
