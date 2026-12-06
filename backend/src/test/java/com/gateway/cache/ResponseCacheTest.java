package com.gateway.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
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
class ResponseCacheTest {

    private static final int REDIS_PORT = 6379;
    private static final CacheDirectives DEFAULT = CacheDirectives.parse(null);
    private static final ApiKeyPrincipal CALLER = caller(null);
    private static final ChatRequest REQUEST = new ChatRequest(
            "m", List.of(new ChatMessage("user", "Hello")), null, null, 100, null, null, null, null);

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;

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

    private static ApiKeyPrincipal caller(Integer ttlSeconds) {
        return new ApiKeyPrincipal(UUID.randomUUID(), "tester", ttlSeconds, ApiKeyLimits.NONE);
    }

    private static ChatResponse answer(String content, String finishReason) {
        return new ChatResponse("id", "chat.completion", 1L, "m",
                List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", content), finishReason)),
                new ChatResponse.Usage(1, 2, 3));
    }

    private ResponseCache cache(StringRedisTemplate template, boolean enabled) {
        return new ResponseCache(template, new ObjectMapper(),
                new CacheProperties(enabled, Duration.ofHours(1), 500), meters, mock(SemanticCache.class));
    }

    private ResponseCache cache() {
        return cache(redis, true);
    }

    private double count(String result) {
        return meters.counter("gateway.cache.requests", "result", result).count();
    }

    private void storeAnswer(ApiKeyPrincipal caller, ChatResponse response) {
        cache().store(cache().lookup(caller, REQUEST, DEFAULT), response);
    }

    private String onlyKey() {
        var keys = redis.keys("gw:v1:cache:*");
        assertThat(keys).hasSize(1);
        return keys.iterator().next();
    }

    @Test
    void returnsAStoredAnswerAndCountsMissesAndHits() {
        storeAnswer(CALLER, answer("Hi", "stop"));

        var lookup = cache().lookup(CALLER, REQUEST, DEFAULT);

        assertThat(lookup.hit()).contains(answer("Hi", "stop"));
        assertThat(lookup.status()).isEqualTo(CacheStatus.HIT);
        assertThat(count("miss")).isEqualTo(1);
        assertThat(count("hit")).isEqualTo(1);
    }

    @Test
    void doesNotShareAnswersBetweenApiKeys() {
        storeAnswer(CALLER, answer("Hi", "stop"));

        assertThat(cache().lookup(caller(null), REQUEST, DEFAULT).hit()).isEmpty();
    }

    @Test
    void expiresEntriesAfterTheDefaultTtlOrTheKeysOwn() {
        storeAnswer(CALLER, answer("Hi", "stop"));
        assertThat(redis.getExpire(onlyKey())).isBetween(3_590L, 3_600L);
        redis.delete(onlyKey());

        storeAnswer(caller(60), answer("Hi", "stop"));

        assertThat(redis.getExpire(onlyKey())).isBetween(50L, 60L);
    }

    @Test
    void doesNothingForAKeyWithATtlOfZeroOrWhenDisabled() {
        var optedOut = cache().lookup(caller(0), REQUEST, DEFAULT);
        var disabled = cache(redis, false).lookup(CALLER, REQUEST, DEFAULT);

        assertThat(optedOut).isEqualTo(CacheLookup.disabled());
        assertThat(disabled).isEqualTo(CacheLookup.disabled());
        assertThat(count("bypass")).isEqualTo(2);
    }

    @Test
    void doesNotCacheForAKeyThatKeepsNoPayloads() {
        var noPayloads = new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, false, ApiKeyLimits.NONE);

        var lookup = cache().lookup(noPayloads, REQUEST, DEFAULT);
        cache().store(lookup, answer("Hi", "stop"));

        assertThat(lookup).isEqualTo(CacheLookup.disabled());
        assertThat(redis.keys("gw:v1:*")).isEmpty();
    }

    @Test
    void noCacheIgnoresTheStoredAnswerAndReplacesIt() {
        storeAnswer(CALLER, answer("Old", "stop"));

        var fresh = cache().lookup(CALLER, REQUEST, CacheDirectives.parse("no-cache"));
        cache().store(fresh, answer("New", "stop"));

        assertThat(fresh.hit()).isEmpty();
        assertThat(cache().lookup(CALLER, REQUEST, DEFAULT).hit()).contains(answer("New", "stop"));
    }

    @Test
    void noStoreSavesNothing() {
        cache().store(cache().lookup(CALLER, REQUEST, CacheDirectives.parse("no-store")), answer("Hi", "stop"));

        assertThat(redis.keys("gw:v1:cache:*")).isEmpty();
    }

    @Test
    void doesNotStoreIncompleteEmptyOrOversizedAnswers() {
        storeAnswer(CALLER, answer("Hi", null));
        storeAnswer(CALLER, answer("Hi", "content_filter"));
        storeAnswer(CALLER, answer("", "length"));
        storeAnswer(CALLER, answer("x".repeat(500), "stop"));

        assertThat(redis.keys("gw:v1:cache:*")).isEmpty();
    }

    @Test
    void treatsAnUnreadableEntryAsAMiss() {
        storeAnswer(CALLER, answer("Hi", "stop"));
        redis.opsForValue().set(onlyKey(), "not json", Duration.ofMinutes(1));

        assertThat(cache().lookup(CALLER, REQUEST, DEFAULT).hit()).isEmpty();
        assertThat(meters.counter("gateway.cache.errors", "operation", "read").count()).isEqualTo(1);
    }

    @Test
    void failsOpenWhenRedisIsUnreachable() {
        var unreachable = factory("localhost", 1);
        var broken = cache(new StringRedisTemplate(unreachable), true);
        try {
            var lookup = broken.lookup(CALLER, REQUEST, DEFAULT);

            assertThat(lookup.hit()).isEmpty();
            assertThatCode(() -> broken.store(lookup, answer("Hi", "stop"))).doesNotThrowAnyException();
            assertThat(meters.counter("gateway.cache.errors", "operation", "read").count()).isEqualTo(1);
            assertThat(meters.counter("gateway.cache.errors", "operation", "store").count()).isEqualTo(1);
        } finally {
            unreachable.destroy();
        }
    }
}
