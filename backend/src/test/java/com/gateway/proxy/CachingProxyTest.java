package com.gateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.gateway.metrics.TestMetrics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.ratelimit.RateLimitService;
import com.gateway.ratelimit.Reservation;
import com.gateway.cache.CacheDirectives;
import com.gateway.cache.CacheProperties;
import com.gateway.cache.CacheStatus;
import com.gateway.cache.ResponseCache;
import com.gateway.cache.SemanticCache;
import com.gateway.prompt.PromptRepository;
import com.gateway.prompt.PromptService;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.ProviderClient;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.provider.compat.ProvidersProperties;
import com.gateway.routing.RouteOverrideRepository;
import com.gateway.routing.RoutingProperties;
import com.gateway.routing.RoutingService;
import com.gateway.usage.RequestLog;
import com.gateway.usage.RequestLogWriter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The proxy pipeline with a real cache: what reaches the provider, the request log and the quota. */
@Testcontainers(disabledWithoutDocker = true)
class CachingProxyTest {

    private static final int REDIS_PORT = 6379;
    private static final ApiKeyPrincipal CALLER = new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, ApiKeyLimits.NONE);
    private static final ChatResponse.Usage USAGE = new ChatResponse.Usage(3, 4, 7);
    private static final ChatResponse ANSWER = new ChatResponse("id", "chat.completion", 1L, "m",
            List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "Hi"), "stop")), USAGE);

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);

    /** Counts upstream calls; its stream can be cut off before the finish reason. */
    private static final class CountingProvider implements ProviderClient {
        private int calls;
        private boolean truncateStream;

        @Override public String name() { return "fake"; }
        @Override public boolean supports(String model) { return true; }
        @Override public ChatResponse chat(ChatRequest request) {
            calls++;
            return ANSWER;
        }
        @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) {
            calls++;
            onChunk.accept(chunk(new ChatChunk.Delta("assistant", "Hi"), null, null));
            if (!truncateStream) {
                onChunk.accept(chunk(new ChatChunk.Delta(null, null), "stop", USAGE));
            }
        }
        private static ChatChunk chunk(ChatChunk.Delta delta, String finishReason, ChatResponse.Usage usage) {
            return new ChatChunk("id", ChatChunk.OBJECT_TYPE, 1L, "m",
                    List.of(new ChatChunk.Choice(0, delta, finishReason)), usage);
        }
    }

    private final CountingProvider provider = new CountingProvider();
    private final RequestLogWriter logWriter = mock(RequestLogWriter.class);
    private final ProviderQuotaTracker quotaTracker = mock(ProviderQuotaTracker.class);
    private final RateLimitService rateLimits = mock(RateLimitService.class);
    private LettuceConnectionFactory connectionFactory;
    private ProxyService service;

    @BeforeEach
    void startWithAnEmptyCache() {
        connectionFactory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT)));
        connectionFactory.afterPropertiesSet();
        var redis = new StringRedisTemplate(connectionFactory);
        redis.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
        var meters = new SimpleMeterRegistry();
        var cache = new ResponseCache(redis, new ObjectMapper(),
                new CacheProperties(true, Duration.ofMinutes(5), 10_000), meters,
                mock(SemanticCache.class));
        when(rateLimits.reserve(any(), any(), any(), any())).thenReturn(Reservation.NONE);
        var recorder = new RequestRecorder(logWriter, quotaTracker, TestMetrics.on(meters));
        var routingProperties = new RoutingProperties(Duration.ofMinutes(1), List.of());
        var routing = new RoutingService(List.of(provider), routingProperties, new ProvidersProperties(Map.of()),
                mock(RouteOverrideRepository.class));
        service = new ProxyService(routing, new FallbackChain(rateLimits, recorder, routingProperties, TestMetrics.on(meters)),
                meters, new ProxyProperties(Duration.ofMinutes(1), 1_000, 100), recorder, cache, rateLimits,
                new PromptService(mock(PromptRepository.class)));
    }

    @AfterEach
    void disconnect() {
        connectionFactory.destroy();
    }

    private ChatExchange prepare(Integer maxTokens) {
        var request = new ChatRequest("m", List.of(new ChatMessage("user", "Hello")),
                null, null, maxTokens, null, null, null, null);
        return service.prepare(request, CALLER, CacheDirectives.parse(null), (name, value) -> { });
    }

    private List<RequestLog> logs(int expected) {
        var captor = ArgumentCaptor.forClass(RequestLog.class);
        verify(logWriter, times(expected)).submit(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void servesARepeatFromTheCacheWithoutTouchingTheProviderOrItsQuota() {
        service.chat(prepare(null));

        var repeat = prepare(null);

        assertThat(repeat.cacheStatus()).isEqualTo(CacheStatus.HIT);
        assertThat(service.chat(repeat)).isEqualTo(ANSWER);
        assertThat(provider.calls).isEqualTo(1);
        assertThat(logs(2)).extracting(RequestLog::cacheHit).containsExactly(false, true);
        assertThat(logs(2).get(1).totalTokens()).isEqualTo(7);
        verify(quotaTracker, times(1)).recordTokens(anyString(), anyLong());
    }

    @Test
    void checksTheRequestRateOfACacheHitButReservesNothingForIt() {
        service.chat(prepare(null));

        service.chat(prepare(null));

        verify(rateLimits, times(2)).checkRequestRate(any(), any());
        verify(rateLimits, times(1)).reserve(any(), any(), any(), any());
    }

    @Test
    void treatsAnOmittedMaxTokensLikeTheDefaultItIsReplacedWith() {
        service.chat(prepare(null));

        assertThat(prepare(100).cacheStatus()).isEqualTo(CacheStatus.HIT);
        assertThat(prepare(99).cacheStatus()).isEqualTo(CacheStatus.MISS);
    }

    @Test
    void cachesACompleteStreamAndServesItStreamedOrNot() {
        service.stream(prepare(null), chunk -> { });

        var replayed = new ArrayList<ChatChunk>();
        var usage = service.stream(prepare(null), replayed::add);

        assertThat(usage).contains(USAGE);
        assertThat(replayed).extracting(ChatChunk::object).containsOnly(ChatChunk.OBJECT_TYPE);
        assertThat(replayed.get(0).choices().get(0).delta().content()).isEqualTo("Hi");
        assertThat(replayed.get(1).choices().get(0).finishReason()).isEqualTo("stop");
        assertThat(replayed.get(2).usage()).isEqualTo(USAGE);
        assertThat(service.chat(prepare(null))).isEqualTo(ANSWER);
        assertThat(provider.calls).isEqualTo(1);
    }

    @Test
    void doesNotCacheAStreamTheProviderCutOff() {
        provider.truncateStream = true;

        service.stream(prepare(null), chunk -> { });

        assertThat(prepare(null).cacheStatus()).isEqualTo(CacheStatus.MISS);
    }

    @Test
    void doesNotCacheAStreamTheClientAbandoned() {
        assertThatThrownBy(() -> service.stream(prepare(null), chunk -> {
            throw new ClientDisconnectedException(new RuntimeException());
        })).isInstanceOf(ClientDisconnectedException.class);

        assertThat(prepare(null).cacheStatus()).isEqualTo(CacheStatus.MISS);
    }

    @Test
    void logsADisconnectDuringAReplayAs499WithoutChargingQuota() {
        service.chat(prepare(null));

        assertThatThrownBy(() -> service.stream(prepare(null), chunk -> {
            throw new ClientDisconnectedException(new RuntimeException());
        })).isInstanceOf(ClientDisconnectedException.class);

        var replayLog = logs(2).get(1);
        assertThat(replayLog.status()).isEqualTo(499);
        assertThat(replayLog.cacheHit()).isTrue();
        verify(quotaTracker, times(1)).recordTokens(anyString(), anyLong());
    }
}
