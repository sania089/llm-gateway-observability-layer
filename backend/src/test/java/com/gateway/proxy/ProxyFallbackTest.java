package com.gateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.gateway.metrics.TestMetrics;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.cache.CacheDirectives;
import com.gateway.cache.CacheLookup;
import com.gateway.cache.ResponseCache;
import com.gateway.cache.StreamAssembler;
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
import com.gateway.ratelimit.RateLimitService;
import com.gateway.ratelimit.Reservation;
import com.gateway.routing.RouteOverrideRepository;
import com.gateway.routing.RoutingProperties;
import com.gateway.routing.RoutingService;
import com.gateway.usage.RequestLog;
import com.gateway.usage.RequestLogWriter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

/** Moving a call from a failing model to its fallback: what the client, the log, the limits and the cache see. */
class ProxyFallbackTest {

    private static final ApiKeyPrincipal CALLER = new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, ApiKeyLimits.NONE);
    private static final ChatResponse.Usage USAGE = new ChatResponse.Usage(3, 4, 7);
    private static final ChatResponse ANSWER = new ChatResponse("id", "chat.completion", 1L, "backup-1",
            List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "Hi"), "stop")), USAGE);
    private static final ChatChunk TEXT_CHUNK = new ChatChunk("id", ChatChunk.OBJECT_TYPE, 1L, "m",
            List.of(new ChatChunk.Choice(0, new ChatChunk.Delta(null, "Hi"), null)), null);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RequestLogWriter logWriter = mock(RequestLogWriter.class);
    private final RateLimitService rateLimits = mock(RateLimitService.class);
    private final ResponseCache cache = mock(ResponseCache.class);
    private final Reservation primaryReservation = mock(Reservation.class);
    private final Reservation backupReservation = mock(Reservation.class);
    private final Map<String, String> headers = new HashMap<>();
    private final ScriptedProvider primary = new ScriptedProvider("primary", "main-");
    private final ScriptedProvider backup = new ScriptedProvider("backup", "backup-");

    /** Fails with {@code failure} when one is set, otherwise answers; can send a chunk before failing. */
    private static final class ScriptedProvider implements ProviderClient {
        private final String name;
        private final String prefix;
        private GatewayException failure;
        private boolean chunkBeforeFailing;
        private final List<String> modelsCalled = new ArrayList<>();

        ScriptedProvider(String name, String prefix) {
            this.name = name;
            this.prefix = prefix;
        }

        @Override public String name() { return name; }
        @Override public boolean supports(String model) { return model.startsWith(prefix); }

        @Override public ChatResponse chat(ChatRequest request) {
            modelsCalled.add(request.model());
            if (failure != null) {
                throw failure;
            }
            return ANSWER;
        }

        @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) {
            modelsCalled.add(request.model());
            if (failure != null && chunkBeforeFailing) {
                onChunk.accept(TEXT_CHUNK);
            }
            if (failure != null) {
                throw failure;
            }
            onChunk.accept(TEXT_CHUNK);
        }
    }

    private static GatewayException failure(HttpStatus status, String code) {
        return new GatewayException(status, "server_error", code, "failed");
    }

    @BeforeEach
    void admitEveryRequestWithoutACache() {
        when(rateLimits.reserve(any(), eq("primary"), any(), any())).thenReturn(primaryReservation);
        when(rateLimits.reserve(any(), eq("backup"), any(), any())).thenReturn(backupReservation);
        when(cache.lookup(any(), any(), any())).thenReturn(CacheLookup.disabled());
        when(cache.assembler(any())).thenReturn(mock(StreamAssembler.class));
    }

    private ProxyService service(Duration requestBudget) {
        var routingProperties = new RoutingProperties(requestBudget,
                List.of(new RoutingProperties.Model("main-1", null, List.of("backup-1"))));
        var recorder = new RequestRecorder(logWriter, mock(ProviderQuotaTracker.class), TestMetrics.on(meters));
        var routing = new RoutingService(List.of(primary, backup), routingProperties,
                new ProvidersProperties(Map.of()), mock(RouteOverrideRepository.class));
        return new ProxyService(routing, new FallbackChain(rateLimits, recorder, routingProperties, TestMetrics.on(meters)),
                meters, new ProxyProperties(Duration.ofMinutes(1), 1_000, 100), recorder, cache, rateLimits,
                new PromptService(mock(PromptRepository.class)));
    }

    private ProxyService service() {
        return service(Duration.ofMinutes(1));
    }

    private ChatExchange prepare(ProxyService target) {
        var request = new ChatRequest("main-1", List.of(new ChatMessage("user", "Hello")),
                null, null, null, null, null, null, null);
        return target.prepare(request, CALLER, CacheDirectives.parse(null), headers::put);
    }

    private RequestLog loggedEntry() {
        var captor = ArgumentCaptor.forClass(RequestLog.class);
        verify(logWriter).submit(captor.capture());
        return captor.getValue();
    }

    @Test
    void answersFromTheFallbackWhenThePrimaryFailsAndSaysSoInTheHeader() {
        primary.failure = failure(HttpStatus.BAD_GATEWAY, "upstream_error");
        var service = service();

        var response = service.chat(prepare(service));

        assertThat(response).isSameAs(ANSWER);
        assertThat(backup.modelsCalled).containsExactly("backup-1");
        assertThat(headers).containsEntry("x-gateway-fallback", "main-1->backup-1");
        assertThat(meters.get("gateway.routing.fallbacks").tag("provider", "primary")
                .tag("reason", "upstream_error").counter().count()).isEqualTo(1);
    }

    @Test
    void logsTheRequestedAndTheServingModelAndSettlesEachTargetsReservation() {
        primary.failure = failure(HttpStatus.BAD_GATEWAY, "upstream_error");
        var service = service();

        service.chat(prepare(service));

        var entry = loggedEntry();
        assertThat(entry.requestedModel()).isEqualTo("main-1");
        assertThat(entry.model()).isEqualTo("backup-1");
        assertThat(entry.provider()).isEqualTo("backup");
        assertThat(entry.fallbackUsed()).isTrue();
        assertThat(entry.status()).isEqualTo(200);
        // The primary was sent the request, so it counts as one request using no tokens.
        verify(primaryReservation).settle(new ChatResponse.Usage(0, 0, 0));
        verify(backupReservation).settle(USAGE);
    }

    @Test
    void cancelsThePrimaryReservationWhenItsCircuitWasOpen() {
        primary.failure = failure(HttpStatus.SERVICE_UNAVAILABLE, "provider_circuit_open");
        var service = service();

        service.chat(prepare(service));

        verify(primaryReservation).cancel();
        verify(primaryReservation, never()).settle(any());
    }

    @Test
    void doesNotFallBackWhenTheProviderRejectedTheRequestItself() {
        primary.failure = failure(HttpStatus.BAD_REQUEST, "provider_rejected_request");
        var service = service();
        var exchange = prepare(service);

        assertThatThrownBy(() -> service.chat(exchange)).isSameAs(primary.failure);

        assertThat(backup.modelsCalled).isEmpty();
        assertThat(headers).doesNotContainKey("x-gateway-fallback");
        assertThat(loggedEntry().fallbackUsed()).isFalse();
    }

    @Test
    void surfacesTheLastFailureWhenEveryTargetFails() {
        primary.failure = failure(HttpStatus.BAD_GATEWAY, "upstream_error");
        backup.failure = failure(HttpStatus.GATEWAY_TIMEOUT, "upstream_timeout");
        var service = service();
        var exchange = prepare(service);

        assertThatThrownBy(() -> service.chat(exchange)).isSameAs(backup.failure);

        var entry = loggedEntry();
        assertThat(entry.status()).isEqualTo(504);
        assertThat(entry.model()).isEqualTo("backup-1");
    }

    @Test
    void skipsAProviderWhoseShareTheKeyHasUsedUpBeforeCallingAnything() {
        when(rateLimits.reserve(any(), eq("primary"), any(), any())).thenThrow(new GatewayException(
                HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", "provider_share_exceeded", "share used"));
        var service = service();

        var exchange = prepare(service);
        service.chat(exchange);

        assertThat(headers).containsEntry("x-gateway-fallback", "main-1->backup-1");
        assertThat(primary.modelsCalled).isEmpty();
        assertThat(backup.modelsCalled).containsExactly("backup-1");
    }

    @Test
    void doesNotFallBackOnALimitThatWouldStopTheFallbackToo() {
        when(rateLimits.reserve(any(), eq("primary"), any(), any())).thenThrow(new GatewayException(
                HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", "budget_exceeded", "budget used"));
        var service = service();

        assertThatThrownBy(() -> prepare(service)).isInstanceOfSatisfying(GatewayException.class,
                ex -> assertThat(ex.code()).isEqualTo("budget_exceeded"));

        verify(rateLimits, never()).reserve(any(), eq("backup"), any(), any());
    }

    @Test
    void streamsFromTheFallbackWhenThePrimaryFailsBeforeAnyOutput() {
        primary.failure = failure(HttpStatus.TOO_MANY_REQUESTS, "provider_rate_limited");
        var service = service();
        var received = new ArrayList<ChatChunk>();

        service.stream(prepare(service), received::add);

        assertThat(received).containsExactly(TEXT_CHUNK);
        assertThat(headers).containsEntry("x-gateway-fallback", "main-1->backup-1");
    }

    @Test
    void neverFallsBackOnceStreamOutputHasReachedTheClient() {
        primary.failure = failure(HttpStatus.BAD_GATEWAY, "upstream_error");
        primary.chunkBeforeFailing = true;
        var service = service();
        var exchange = prepare(service);
        var received = new ArrayList<ChatChunk>();

        assertThatThrownBy(() -> service.stream(exchange, received::add)).isSameAs(primary.failure);

        assertThat(received).containsExactly(TEXT_CHUNK);
        assertThat(backup.modelsCalled).isEmpty();
    }

    @Test
    void stopsFallingBackOnceTheRequestBudgetIsSpent() {
        primary.failure = failure(HttpStatus.BAD_GATEWAY, "upstream_error");
        var service = service(Duration.ZERO);
        var exchange = prepare(service);

        assertThatThrownBy(() -> service.chat(exchange)).isSameAs(primary.failure);

        assertThat(backup.modelsCalled).isEmpty();
    }

    @Test
    void doesNotCacheAnAnswerAFallbackServed() {
        primary.failure = failure(HttpStatus.BAD_GATEWAY, "upstream_error");
        var service = service();

        service.chat(prepare(service));

        verify(cache, never()).store(any(), any());
    }

    @Test
    void cachesAnAnswerTheRequestedModelServed() {
        var service = service();

        service.chat(prepare(service));

        verify(cache).store(any(), eq(ANSWER));
        assertThat(headers).doesNotContainKey("x-gateway-fallback");
    }
}
