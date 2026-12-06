package com.gateway.proxy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.gateway.metrics.TestMetrics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.cache.CacheDirectives;
import com.gateway.cache.CacheProperties;
import com.gateway.cache.ResponseCache;
import com.gateway.cache.SemanticCache;
import com.gateway.prompt.PromptRepository;
import com.gateway.prompt.PromptService;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.ProviderClient;
import com.gateway.provider.compat.CircuitBreakerProperties;
import com.gateway.provider.compat.OpenAiCompatibleClient;
import com.gateway.provider.compat.ProviderProperties;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.provider.compat.ProvidersProperties;
import com.gateway.provider.compat.ResilientProviderClient;
import com.gateway.ratelimit.RateLimitService;
import com.gateway.ratelimit.Reservation;
import com.gateway.routing.RouteOverrideRepository;
import com.gateway.routing.RoutingProperties;
import com.gateway.routing.RoutingService;
import com.gateway.usage.RequestLogWriter;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Two fake providers behind the real HTTP client, retries and circuit breaker: the primary is killed, slowed down
 * and brought back, and the client must never see an error while the fallback can answer.
 */
class ProviderFailoverTest {

    private static final String PATH = "/chat/completions";
    private static final String PRIMARY_MODEL = "gemini-test";
    private static final String FALLBACK_MODEL = "openai/gpt-oss-test";
    private static final ApiKeyPrincipal CALLER = new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, ApiKeyLimits.NONE);
    /** Opens after 4 calls of which half failed; probes again 200 ms later. */
    private static final CircuitBreakerProperties BREAKER =
            new CircuitBreakerProperties(50, 4, 4, Duration.ofMillis(200), 1);

    @RegisterExtension
    static WireMockExtension primary = WireMockExtension.newInstance().build();

    @RegisterExtension
    static WireMockExtension fallback = WireMockExtension.newInstance().build();

    private final Map<String, String> headers = new HashMap<>();
    private ProxyService service;

    private static String completion(String model) {
        return """
                {"id":"c1","object":"chat.completion","created":1,"model":"%s",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"Hi"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":2,"completion_tokens":1,"total_tokens":3}}""".formatted(model);
    }

    private static MappingBuilder answers(String model) {
        return post(urlEqualTo(PATH)).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody(completion(model)));
    }

    private static ProviderClient provider(String name, String baseUrl, String prefix) {
        // Two tries per call, a short backoff, and a read timeout short enough to test a slow provider.
        var properties = new ProviderProperties(baseUrl, "test-key", Duration.ofSeconds(1), Duration.ofMillis(300),
                List.of(prefix), 2, Duration.ofMillis(10), Duration.ofMillis(50), 0, 0, Duration.ofSeconds(1), null);
        var breaker = CircuitBreaker.of(name, ResilientProviderClient.circuitBreakerConfig(BREAKER));
        return new ResilientProviderClient(new OpenAiCompatibleClient(name, properties, new ObjectMapper()),
                properties, breaker, mock(ProviderQuotaTracker.class), new SimpleMeterRegistry());
    }

    @BeforeEach
    void startWithAHealthyFallback() {
        fallback.stubFor(answers(FALLBACK_MODEL));
        var meters = new SimpleMeterRegistry();
        var rateLimits = mock(RateLimitService.class);
        when(rateLimits.reserve(any(), any(), any(), any())).thenReturn(Reservation.NONE);
        var routingProperties = new RoutingProperties(Duration.ofSeconds(30),
                List.of(new RoutingProperties.Model(PRIMARY_MODEL, null, List.of(FALLBACK_MODEL))));
        var providers = List.of(provider("gemini", primary.baseUrl(), "gemini-"),
                provider("groq", fallback.baseUrl(), "openai/"));
        var recorder = new RequestRecorder(mock(RequestLogWriter.class), mock(ProviderQuotaTracker.class),
                TestMetrics.on(meters));
        var routing = new RoutingService(providers, routingProperties, new ProvidersProperties(Map.of()),
                mock(RouteOverrideRepository.class));
        var cache = new ResponseCache(mock(StringRedisTemplate.class), new ObjectMapper(),
                new CacheProperties(false, Duration.ofMinutes(1), 1_000), meters,
                mock(SemanticCache.class));
        service = new ProxyService(routing, new FallbackChain(rateLimits, recorder, routingProperties, TestMetrics.on(meters)),
                meters, new ProxyProperties(Duration.ofMinutes(1), 1_000, 100), recorder, cache, rateLimits,
                new PromptService(mock(PromptRepository.class)));
    }

    private ChatExchange prepare(boolean stream) {
        var request = new ChatRequest(PRIMARY_MODEL, List.of(new ChatMessage("user", "Hello")),
                null, null, null, stream, null, null, null);
        return service.prepare(request, CALLER, CacheDirectives.parse(null), headers::put);
    }

    private ChatResponse chat() {
        return service.chat(prepare(false));
    }

    @Test
    void killingThePrimaryProviderSendsTrafficToTheFallbackWithNoClientError() {
        primary.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));

        for (int i = 0; i < 6; i++) {
            assertThat(chat().model()).isEqualTo(FALLBACK_MODEL);
        }

        assertThat(headers).containsEntry("x-gateway-fallback", PRIMARY_MODEL + "->" + FALLBACK_MODEL);
        // Two requests with two tries each open the circuit; after that the primary is not called at all.
        primary.verify(4, postRequestedFor(urlEqualTo(PATH)));
        fallback.verify(6, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void aSlowPrimaryTimesOutAndTheFallbackAnswers() {
        primary.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withFixedDelay(1_000)
                .withHeader("Content-Type", "application/json").withBody(completion(PRIMARY_MODEL))));

        assertThat(chat().model()).isEqualTo(FALLBACK_MODEL);
    }

    @Test
    void trafficReturnsToThePrimaryOnceItRecovers() {
        primary.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(500)));
        chat();
        chat();
        primary.resetAll();
        primary.stubFor(answers(PRIMARY_MODEL));

        // The circuit is open for 200 ms, then a probe succeeds and closes it.
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(50))
                .until(() -> chat().model().equals(PRIMARY_MODEL));
        assertThat(chat().model()).isEqualTo(PRIMARY_MODEL);
    }

    @Test
    void streamsFromTheFallbackWhenThePrimaryIsDown() {
        primary.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));
        fallback.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream").withBody("""
                        data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"%s","choices":[{"index":0,"delta":{"content":"Hi"}}]}

                        data: [DONE]

                        """.formatted(FALLBACK_MODEL))));
        var received = new ArrayList<ChatChunk>();

        service.stream(prepare(true), received::add);

        assertThat(received).extracting(ChatChunk::model).containsExactly(FALLBACK_MODEL);
        assertThat(headers).containsEntry("x-gateway-fallback", PRIMARY_MODEL + "->" + FALLBACK_MODEL);
    }
}
