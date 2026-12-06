package com.gateway.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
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

/** Real Redis, fake embeddings: similar wording is simulated with nearby vectors. Skipped without Docker. */
@Testcontainers(disabledWithoutDocker = true)
class SemanticCacheTest {

    private static final int REDIS_PORT = 6379;
    private static final CacheDirectives DEFAULT = CacheDirectives.parse(null);
    private static final ApiKeyPrincipal CALLER =
            new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, ApiKeyLimits.NONE);
    private static final float[] DIRECTION = {1f, 0f};
    private static final float[] NEAR_DIRECTION = {0.99f, 0.05f};
    private static final float[] OTHER_DIRECTION = {0f, 1f};

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);

    private final EmbeddingClient embeddings = mock(EmbeddingClient.class);
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;

    @BeforeEach
    void connect() {
        connectionFactory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT)),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
        when(embeddings.isAvailable()).thenReturn(true);
    }

    @AfterEach
    void disconnect() {
        connectionFactory.destroy();
    }

    private ResponseCache cache(int maxEntries) {
        var meters = new SimpleMeterRegistry();
        var settings = new SemanticCacheProperties(true, "gemini", "embed", 0.95, maxEntries, 0, Duration.ofSeconds(1));
        var semantic = new SemanticCache(settings, embeddings, redis, new ObjectMapper(), meters);
        return new ResponseCache(redis, new ObjectMapper(),
                new CacheProperties(true, Duration.ofHours(1), 10_000), meters, semantic);
    }

    private static ChatRequest ask(String text) {
        return new ChatRequest("m", List.of(new ChatMessage("user", text)), null, null, 100, null, null, null, null);
    }

    private static ChatResponse answer(String content) {
        return new ChatResponse("id", "chat.completion", 1L, "m",
                List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", content), "stop")),
                new ChatResponse.Usage(1, 2, 3));
    }

    private void embedAs(String text, float[] vector) {
        when(embeddings.embed(org.mockito.ArgumentMatchers.contains(text))).thenReturn(Optional.of(vector));
    }

    private void remember(ResponseCache cache, String text, String reply) {
        cache.store(cache.lookup(CALLER, ask(text), DEFAULT), answer(reply));
    }

    @Test
    void answersARewordedQuestionFromTheCache() {
        embedAs("capital of France", DIRECTION);
        embedAs("France's capital city", NEAR_DIRECTION);
        var cache = cache(10);
        remember(cache, "capital of France", "Paris");

        var lookup = cache.lookup(CALLER, ask("France's capital city"), DEFAULT);

        assertThat(lookup.hit()).contains(answer("Paris"));
    }

    @Test
    void doesNotAnswerAnUnrelatedQuestionFromTheCache() {
        embedAs("capital of France", DIRECTION);
        embedAs("how to bake bread", OTHER_DIRECTION);
        var cache = cache(10);
        remember(cache, "capital of France", "Paris");

        assertThat(cache.lookup(CALLER, ask("how to bake bread"), DEFAULT).hit()).isEmpty();
    }

    @Test
    void neverSharesAnswersBetweenApiKeys() {
        embedAs("capital of France", DIRECTION);
        embedAs("France's capital city", NEAR_DIRECTION);
        var cache = cache(10);
        remember(cache, "capital of France", "Paris");
        var other = new ApiKeyPrincipal(UUID.randomUUID(), "other", null, ApiKeyLimits.NONE);

        assertThat(cache.lookup(other, ask("France's capital city"), DEFAULT).hit()).isEmpty();
    }

    @Test
    void keepsAtMostTheConfiguredNumberOfVectorsPerKey() {
        var cache = cache(2);
        for (int i = 0; i < 4; i++) {
            embedAs("question " + i, new float[] {1f, i});
            remember(cache, "question " + i, "answer " + i);
        }

        var scopes = redis.keys("gw:v1:sem:*");
        assertThat(scopes).hasSize(1);
        assertThat(redis.opsForZSet().size(scopes.iterator().next())).isEqualTo(2);
    }

    @Test
    void servesFromTheExactCacheWithoutEmbedding() {
        embedAs("capital of France", DIRECTION);
        var cache = cache(10);
        remember(cache, "capital of France", "Paris");
        org.mockito.Mockito.clearInvocations(embeddings);

        assertThat(cache.lookup(CALLER, ask("capital of France"), DEFAULT).hit()).contains(answer("Paris"));
        org.mockito.Mockito.verify(embeddings, org.mockito.Mockito.never()).embed(anyString());
    }

    @Test
    void failsOpenWhenEmbeddingsAreUnavailable() {
        when(embeddings.embed(anyString())).thenReturn(Optional.empty());
        var cache = cache(10);

        var lookup = cache.lookup(CALLER, ask("anything"), DEFAULT);

        assertThat(lookup.hit()).isEmpty();
        assertThat(lookup.slot()).isPresent();
    }

    @Test
    void roundTripsAVectorThroughItsStoredForm() {
        var vector = new float[] {0.25f, -0.5f, 0.125f};

        assertThat(SemanticCache.decode("key|" + SemanticCache.encode(vector))).containsExactly(vector);
    }

    @Test
    void normalizesEmbeddingsToUnitLength() {
        assertThat(EmbeddingClient.normalized(new float[] {3f, 4f})).containsExactly(0.6f, 0.8f);
    }
}
