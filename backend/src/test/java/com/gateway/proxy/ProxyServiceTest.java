package com.gateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.gateway.metrics.GatewayMetrics;
import com.gateway.metrics.TestMetrics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.ratelimit.RateLimitService;
import com.gateway.ratelimit.Reservation;
import com.gateway.cache.CacheDirectives;
import com.gateway.cache.CacheProperties;
import com.gateway.cache.ResponseCache;
import com.gateway.cache.SemanticCache;
import com.gateway.common.error.GatewayException;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;

class ProxyServiceTest {

    private static final ChatResponse RESPONSE = new ChatResponse("id", "chat.completion", 1L, "gpt-4o", List.of(), null);
    private static final ChatResponse.Usage USAGE = new ChatResponse.Usage(3, 4, 7);
    private static final ChatChunk TEXT_CHUNK = new ChatChunk("id", ChatChunk.OBJECT_TYPE, 1L, "gpt-4o",
            List.of(new ChatChunk.Choice(0, new ChatChunk.Delta(null, "Hi"), null)), null);
    private static final ChatChunk USAGE_CHUNK = new ChatChunk("id", ChatChunk.OBJECT_TYPE, 1L, "gpt-4o",
            List.of(), USAGE);

    private static final ProxyProperties PROPERTIES = new ProxyProperties(java.time.Duration.ofMinutes(1), 50, 100);
    private static final RoutingProperties ROUTING = new RoutingProperties(java.time.Duration.ofMinutes(1), List.of());

    private static final ApiKeyPrincipal CALLER = new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, ApiKeyLimits.NONE);

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final RequestLogWriter logWriter = mock(RequestLogWriter.class);
    private final ProviderQuotaTracker quotaTracker = mock(ProviderQuotaTracker.class);
    private final GatewayMetrics metrics = TestMetrics.on(meterRegistry);
    private final RequestRecorder recorder = new RequestRecorder(logWriter, quotaTracker, metrics);
    private final ProviderClient fakeProvider = new ProviderClient() {
        @Override public String name() { return "fake"; }
        @Override public boolean supports(String model) { return model.startsWith("gpt-"); }
        @Override public ChatResponse chat(ChatRequest request) { return RESPONSE; }
        @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) {
            onChunk.accept(TEXT_CHUNK);
            onChunk.accept(USAGE_CHUNK);
        }
    };
    /** Caching is off here; CachingProxyTest covers it against a real Redis. */
    private final ResponseCache cache = new ResponseCache(mock(StringRedisTemplate.class), new ObjectMapper(),
            new CacheProperties(false, java.time.Duration.ofMinutes(1), 1_000), new SimpleMeterRegistry(),
            mock(SemanticCache.class));
    private final RateLimitService rateLimits = mock(RateLimitService.class);
    private final Reservation reservation = mock(Reservation.class);
    private final ProxyService service = serviceFor(fakeProvider);

    @BeforeEach
    void admitEveryRequest() {
        when(rateLimits.reserve(any(), any(), any(), any())).thenReturn(reservation);
    }

    private ProxyService serviceFor(ProviderClient provider) {
        var routing = new RoutingService(List.of(provider), ROUTING, new ProvidersProperties(Map.of()),
                mock(RouteOverrideRepository.class));
        return new ProxyService(routing, new FallbackChain(rateLimits, recorder, ROUTING, metrics),
                meterRegistry, PROPERTIES, recorder, cache, rateLimits,
                new PromptService(mock(PromptRepository.class)));
    }

    private static ChatExchange prepare(ProxyService target, ChatRequest request) {
        return target.prepare(request, CALLER, CacheDirectives.parse(null), (name, value) -> { });
    }

    private static ChatResponse chat(ProxyService target, ChatRequest request) {
        return target.chat(prepare(target, request));
    }

    private static Optional<ChatResponse.Usage> stream(ProxyService target, ChatRequest request,
                                                       Consumer<ChatChunk> onChunk) {
        return target.stream(prepare(target, request), onChunk);
    }

    private ChatRequest requestFor(String model) {
        return new ChatRequest(model, List.of(new ChatMessage("user", "hi")), null, null, null, null, null, null, null);
    }

    @Test
    void routesToProviderSupportingTheModelAndRecordsMetric() {
        assertThat(chat(service, requestFor("gpt-4o"))).isSameAs(RESPONSE);
        assertThat(meterRegistry.get("gateway.provider.requests")
                .tag("provider", "fake").tag("outcome", "success").timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get("gateway.requests")
                .tag("model", "gpt-4o").tag("status", "200").counter().count()).isEqualTo(1);
    }

    @Test
    void rejectsUnknownModelWith404() {
        assertThatThrownBy(() -> chat(service, requestFor("mystery-1")))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void streamsChunksAndReturnsUsageFromTheFinalChunk() {
        var received = new ArrayList<ChatChunk>();

        var usage = stream(service, requestFor("gpt-4o"), received::add);

        assertThat(received).containsExactly(TEXT_CHUNK, USAGE_CHUNK);
        assertThat(usage).contains(USAGE);
        assertThat(meterRegistry.get("gateway.provider.requests")
                .tag("outcome", "success").timer().count()).isEqualTo(1);
    }

    @Test
    void returnsNoUsageWhenStreamEndsWithoutOne() {
        var provider = new ProviderClient() {
            @Override public String name() { return "quiet"; }
            @Override public boolean supports(String model) { return true; }
            @Override public ChatResponse chat(ChatRequest request) { return RESPONSE; }
            @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) {
                onChunk.accept(TEXT_CHUNK);
            }
        };

        var usage = stream(serviceFor(provider), requestFor("any"), chunk -> { });

        assertThat(usage).isEmpty();
    }

    @Test
    void recordsErrorOutcomeWhenStreamFails() {
        Consumer<ChatChunk> failingSink = chunk -> { throw new IllegalStateException("client gone"); };

        assertThatThrownBy(() -> stream(service, requestFor("gpt-4o"), failingSink))
                .isInstanceOf(IllegalStateException.class);

        assertThat(meterRegistry.get("gateway.provider.requests")
                .tag("outcome", "error").timer().count()).isEqualTo(1);
    }

    @Test
    void rejectsPromptsOverTheInputLimitWith413() {
        var big = new ChatRequest("gpt-4o", List.of(new ChatMessage("user", "x".repeat(51))),
                null, null, null, null, null, null, null);

        assertThatThrownBy(() -> chat(service, big))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.status()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));
    }

    @Test
    void rejectsNonPositiveMaxTokens() {
        var request = requestFor("gpt-4o").withMaxTokens(0);

        assertThatThrownBy(() -> chat(service, request))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void capsOrDefaultsMaxTokensBeforeCallingTheProvider() {
        var seen = new ArrayList<Integer>();
        var provider = new ProviderClient() {
            @Override public String name() { return "spy"; }
            @Override public boolean supports(String model) { return true; }
            @Override public ChatResponse chat(ChatRequest request) {
                seen.add(request.maxTokens());
                return RESPONSE;
            }
            @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) { }
        };
        var spyService = serviceFor(provider);

        chat(spyService, requestFor("any"));
        chat(spyService, requestFor("any").withMaxTokens(5000));
        chat(spyService, requestFor("any").withMaxTokens(10));

        assertThat(seen).containsExactly(100, 100, 10);
    }

    private RequestLog submittedLog() {
        var captor = ArgumentCaptor.forClass(RequestLog.class);
        verify(logWriter).submit(captor.capture());
        return captor.getValue();
    }

    @Test
    void logsProviderLatencyAndTokensForASuccessfulCall() {
        chat(service, requestFor("gpt-4o"));

        var entry = submittedLog();
        assertThat(entry.apiKeyId()).isEqualTo(CALLER.id());
        assertThat(entry.model()).isEqualTo("gpt-4o");
        assertThat(entry.provider()).isEqualTo("fake");
        assertThat(entry.status()).isEqualTo(200);
        assertThat(entry.errorCode()).isNull();
    }

    @Test
    void logsTokenUsageReportedAtTheEndOfAStream() {
        stream(service, requestFor("gpt-4o"), chunk -> { });

        var entry = submittedLog();
        assertThat(entry.promptTokens()).isEqualTo(3);
        assertThat(entry.completionTokens()).isEqualTo(4);
        assertThat(entry.totalTokens()).isEqualTo(7);
        assertThat(entry.tokensEstimated()).isFalse();
        verify(quotaTracker).recordTokens("fake", 7);
    }

    @Test
    void estimatesTokensFromTextWhenTheResponseHasNoUsage() {
        // 8 prompt characters and 12 completion characters, at about 4 per token.
        var answer = new ChatResponse("id", "chat.completion", 1L, "m",
                List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "twelve chars"), "stop")), null);
        var provider = new ProviderClient() {
            @Override public String name() { return "silent"; }
            @Override public boolean supports(String model) { return true; }
            @Override public ChatResponse chat(ChatRequest request) { return answer; }
            @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) { }
        };
        var request = new ChatRequest("m", List.of(new ChatMessage("user", "12345678")),
                null, null, null, null, null, null, null);

        chat(serviceFor(provider), request);

        var entry = submittedLog();
        assertThat(entry.promptTokens()).isEqualTo(2);
        assertThat(entry.completionTokens()).isEqualTo(3);
        assertThat(entry.totalTokens()).isEqualTo(5);
        assertThat(entry.tokensEstimated()).isTrue();
        verify(quotaTracker).recordTokens("silent", 5);
    }

    @Test
    void logsStatusAndErrorCodeWhenTheModelIsUnknown() {
        assertThatThrownBy(() -> chat(service, requestFor("mystery-1"))).isInstanceOf(GatewayException.class);

        var entry = submittedLog();
        assertThat(entry.status()).isEqualTo(404);
        assertThat(entry.errorCode()).isEqualTo("model_not_found");
        assertThat(entry.provider()).isNull();
        assertThat(entry.totalTokens()).isNull();
        verifyNoInteractions(quotaTracker);
    }

    @Test
    void reservesWithTheCappedRequestAndSettlesTheReportedUsage() {
        stream(service, requestFor("gpt-4o"), chunk -> { });

        verify(rateLimits).reserve(eq(CALLER), eq("fake"), eq(requestFor("gpt-4o").withMaxTokens(100)), any());
        verify(reservation).settle(USAGE);
    }

    @Test
    void logsARateLimitedRequestAs429WithoutReservingOrCallingTheProvider() {
        doThrow(new GatewayException(HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", "rate_limit_exceeded",
                "slow down")).when(rateLimits).checkRequestRate(eq(CALLER), any());

        assertThatThrownBy(() -> chat(service, requestFor("gpt-4o"))).isInstanceOf(GatewayException.class);

        var entry = submittedLog();
        assertThat(entry.status()).isEqualTo(429);
        assertThat(entry.errorCode()).isEqualTo("rate_limit_exceeded");
        verify(rateLimits, never()).reserve(any(), any(), any(), any());
        assertThat(meterRegistry.find("gateway.provider.requests").timer()).isNull();
    }

    @Test
    void releasesTheHeldTokensWhenTheProviderFails() {
        var request = requestFor("any");

        assertThatThrownBy(() -> chat(serviceFor(failingProvider("upstream_error")), request))
                .isInstanceOf(GatewayException.class);

        verify(reservation).settle(new ChatResponse.Usage(0, 0, 0));
    }

    @Test
    void cancelsTheReservationWhenNothingWasSentUpstream() {
        var request = requestFor("any");

        assertThatThrownBy(() -> chat(serviceFor(failingProvider("provider_quota_protected")), request))
                .isInstanceOf(GatewayException.class);

        verify(reservation).cancel();
        verify(reservation, never()).settle(any());
    }

    private static ProviderClient failingProvider(String errorCode) {
        var failure = new GatewayException(HttpStatus.BAD_GATEWAY, "server_error", errorCode, "failed");
        var provider = mock(ProviderClient.class);
        when(provider.name()).thenReturn("failing");
        when(provider.supports(any())).thenReturn(true);
        when(provider.chat(any())).thenThrow(failure);
        return provider;
    }

    @Test
    void logsClientDisconnectDuringAStreamAs499() {
        Consumer<ChatChunk> goneClient = chunk -> { throw new ClientDisconnectedException(new RuntimeException()); };

        assertThatThrownBy(() -> stream(service, requestFor("gpt-4o"), goneClient))
                .isInstanceOf(ClientDisconnectedException.class);

        var entry = submittedLog();
        assertThat(entry.status()).isEqualTo(499);
        // The provider had already produced "Hi" (1 token) for the prompt "hi" (1 token).
        assertThat(entry.totalTokens()).isEqualTo(2);
        assertThat(entry.tokensEstimated()).isTrue();
    }
}
