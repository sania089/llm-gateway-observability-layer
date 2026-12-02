package com.gateway.provider.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.ProviderClient;
import com.gateway.provider.RequestDeadline;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ResilientProviderClientTest {

    private static final ChatRequest REQUEST = new ChatRequest(
            "gemini-2.0-flash", List.of(new ChatMessage("user", "hi")), null, null, null, null, null, null, null);
    private static final ChatResponse OK = new ChatResponse("id", "chat.completion", 1L, "m", List.of(), null);
    private static final ChatChunk CHUNK = new ChatChunk("c", ChatChunk.OBJECT_TYPE, 1L, "m", List.of(), null);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<Duration> sleeps = new ArrayList<>();
    private final ProviderQuotaTracker quotaTracker = mock(ProviderQuotaTracker.class);

    private static GatewayException transientFailure(Duration retryAfter) {
        return new GatewayException(HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", "provider_rate_limited",
                "limited", true, retryAfter);
    }

    private static GatewayException permanentFailure() {
        return new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", "provider_rejected_request", "bad");
    }

    private ProviderProperties props(int attempts, int rpm, int concurrent, Duration maxWait) {
        return new ProviderProperties("http://x", "k", Duration.ofSeconds(1), Duration.ofSeconds(1),
                List.of("gemini-"), attempts, Duration.ofMillis(100), Duration.ofSeconds(2), rpm, concurrent, maxWait, null);
    }

    /** Big enough that the breaker never opens unless a test means it to. */
    private static final CircuitBreakerProperties LENIENT_BREAKER =
            new CircuitBreakerProperties(100, 100, 100, Duration.ofMinutes(1), 1);
    /** Opens after 4 calls of which at least half failed. */
    private static final CircuitBreakerProperties STRICT_BREAKER =
            new CircuitBreakerProperties(50, 4, 4, Duration.ofMinutes(1), 1);

    private ResilientProviderClient wrap(ProviderClient delegate, ProviderProperties properties) {
        return wrap(delegate, properties, breaker(LENIENT_BREAKER));
    }

    private ResilientProviderClient wrap(ProviderClient delegate, ProviderProperties properties,
                                         CircuitBreaker breaker) {
        return new ResilientProviderClient(delegate, properties, breaker, quotaTracker, meters, sleeps::add);
    }

    private static CircuitBreaker breaker(CircuitBreakerProperties settings) {
        return CircuitBreaker.of("scripted", ResilientProviderClient.circuitBreakerConfig(settings));
    }

    /** Fails with the given exceptions in order, then succeeds. */
    private static final class Scripted implements ProviderClient {
        private final List<GatewayException> failures;
        private final boolean emitChunkBeforeFailing;
        int calls;

        Scripted(boolean emitChunkBeforeFailing, GatewayException... failures) {
            this.failures = List.of(failures);
            this.emitChunkBeforeFailing = emitChunkBeforeFailing;
        }

        @Override public String name() { return "scripted"; }
        @Override public boolean supports(String model) { return true; }

        @Override public ChatResponse chat(ChatRequest request) {
            if (calls < failures.size()) {
                throw failures.get(calls++);
            }
            calls++;
            return OK;
        }

        @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) {
            if (calls < failures.size()) {
                if (emitChunkBeforeFailing) {
                    onChunk.accept(CHUNK);
                }
                throw failures.get(calls++);
            }
            calls++;
            onChunk.accept(CHUNK);
        }
    }

    @Test
    void retriesTransientFailuresThenSucceeds() {
        var delegate = new Scripted(false, transientFailure(null), transientFailure(null));

        var response = wrap(delegate, props(3, 0, 0, null)).chat(REQUEST);

        assertThat(response).isSameAs(OK);
        assertThat(delegate.calls).isEqualTo(3);
        assertThat(sleeps).hasSize(2);
        assertThat(meters.get("gateway.provider.retries").tag("provider", "scripted").counter().count()).isEqualTo(2);
    }

    @Test
    void chargesEveryAttemptToTheQuotaIncludingRetries() {
        var delegate = new Scripted(false, transientFailure(null));

        wrap(delegate, props(3, 0, 0, null)).chat(REQUEST);

        verify(quotaTracker, times(2)).recordRequest("scripted");
    }

    @Test
    void stopsAfterMaxAttemptsAndSurfacesTheLastError() {
        var delegate = new Scripted(false, transientFailure(null), transientFailure(null), transientFailure(null));

        assertThatThrownBy(() -> wrap(delegate, props(3, 0, 0, null)).chat(REQUEST))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(delegate.calls).isEqualTo(3);
    }

    @Test
    void neverRetriesClientErrors() {
        var delegate = new Scripted(false, permanentFailure());

        assertThatThrownBy(() -> wrap(delegate, props(3, 0, 0, null)).chat(REQUEST))
                .isInstanceOf(GatewayException.class);

        assertThat(delegate.calls).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void honoursRetryAfterWhenWithinTheBackoffCap() {
        var delegate = new Scripted(false, transientFailure(Duration.ofSeconds(1)));

        wrap(delegate, props(2, 0, 0, null)).chat(REQUEST);

        assertThat(sleeps).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void givesUpImmediatelyWhenRetryAfterExceedsTheCap() {
        var delegate = new Scripted(false, transientFailure(Duration.ofSeconds(30)));

        assertThatThrownBy(() -> wrap(delegate, props(3, 0, 0, null)).chat(REQUEST))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.retryAfter()).isEqualTo(Duration.ofSeconds(30)));

        assertThat(delegate.calls).isEqualTo(1);
    }

    @Test
    void retriesStreamsThatFailBeforeTheFirstChunk() {
        var delegate = new Scripted(false, transientFailure(null));
        var received = new ArrayList<ChatChunk>();

        wrap(delegate, props(3, 0, 0, null)).streamChat(REQUEST, received::add);

        assertThat(received).hasSize(1);
        assertThat(delegate.calls).isEqualTo(2);
    }

    @Test
    void doesNotRetryStreamsOnceOutputHasReachedTheClient() {
        var delegate = new Scripted(true, transientFailure(null));
        var received = new ArrayList<ChatChunk>();

        assertThatThrownBy(() -> wrap(delegate, props(3, 0, 0, null)).streamChat(REQUEST, received::add))
                .isInstanceOf(GatewayException.class);

        assertThat(received).hasSize(1);
        assertThat(delegate.calls).isEqualTo(1);
    }

    @Test
    void throttleRejectsWith429AndRetryAfterWhenRequestsPerMinuteIsExhausted() {
        var delegate = new Scripted(false);
        var client = wrap(delegate, props(1, 2, 0, Duration.ofMillis(50)));

        client.chat(REQUEST);
        client.chat(REQUEST);

        assertThatThrownBy(() -> client.chat(REQUEST))
                .isInstanceOfSatisfying(GatewayException.class, ex -> {
                    assertThat(ex.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.code()).isEqualTo("provider_quota_protected");
                    assertThat(ex.retryAfter()).isPositive();
                });
        assertThat(delegate.calls).isEqualTo(2);
        // A call rejected locally never reaches the provider, so it costs no quota.
        verify(quotaTracker, times(2)).recordRequest("scripted");
    }

    @Test
    void opensTheCircuitAfterRepeatedProviderFailuresAndThenFailsFastWithoutCallingIt() {
        var delegate = new Scripted(false, transientFailure(null), transientFailure(null),
                transientFailure(null), transientFailure(null));
        var breaker = breaker(STRICT_BREAKER);
        var client = wrap(delegate, props(1, 0, 0, null), breaker);
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.chat(REQUEST)).isInstanceOf(GatewayException.class);
        }

        assertThatThrownBy(() -> client.chat(REQUEST))
                .isInstanceOfSatisfying(GatewayException.class, ex -> {
                    assertThat(ex.code()).isEqualTo("provider_circuit_open");
                    assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.retryable()).isFalse();
                });
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(delegate.calls).isEqualTo(4);
        // A call refused by the breaker never reaches the provider, so it costs no quota.
        verify(quotaTracker, times(4)).recordRequest("scripted");
    }

    @Test
    void keepsTheCircuitClosedWhenTheProviderOnlyRejectsBadRequests() {
        var delegate = new Scripted(false, permanentFailure(), permanentFailure(), permanentFailure(),
                permanentFailure());
        var breaker = breaker(STRICT_BREAKER);
        var client = wrap(delegate, props(1, 0, 0, null), breaker);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.chat(REQUEST)).isInstanceOf(GatewayException.class);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void ignoresCallsTheLocalThrottleRejectedBecauseTheyNeverReachedTheProvider() {
        var breaker = breaker(STRICT_BREAKER);
        var client = wrap(new Scripted(false), props(1, 1, 0, Duration.ofMillis(10)), breaker);
        client.chat(REQUEST);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.chat(REQUEST)).isInstanceOfSatisfying(GatewayException.class,
                    ex -> assertThat(ex.code()).isEqualTo("provider_quota_protected"));
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void closesTheCircuitAgainWhenAHalfOpenProbeSucceeds() {
        var breaker = breaker(STRICT_BREAKER);
        breaker.transitionToOpenState();
        // What the breaker does on its own once openDuration has passed.
        breaker.transitionToHalfOpenState();

        var response = wrap(new Scripted(false), props(1, 0, 0, null), breaker).chat(REQUEST);

        assertThat(response).isSameAs(OK);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void stopsRetryingWhenTheWaitWouldEndAfterTheRequestDeadline() {
        var delegate = new Scripted(false, transientFailure(Duration.ofSeconds(1)));
        var client = wrap(delegate, props(3, 0, 0, null));

        assertThatThrownBy(() -> RequestDeadline.runBefore(Instant.now().plusMillis(200),
                () -> client.chat(REQUEST))).isInstanceOf(GatewayException.class);

        assertThat(delegate.calls).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void throttleCapsConcurrentCalls() throws Exception {
        var inFlight = new java.util.concurrent.atomic.AtomicInteger();
        var peak = new java.util.concurrent.atomic.AtomicInteger();
        var slow = new ProviderClient() {
            @Override public String name() { return "slow"; }
            @Override public boolean supports(String model) { return true; }
            @Override public ChatResponse chat(ChatRequest request) {
                peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(40);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                inFlight.decrementAndGet();
                return OK;
            }
            @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) { }
        };
        var client = wrap(slow, props(1, 0, 2, Duration.ofSeconds(5)));

        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 8; i++) {
                futures.add(executor.submit(() -> client.chat(REQUEST)));
            }
            for (var future : futures) {
                future.get();
            }
        }

        assertThat(peak.get()).isLessThanOrEqualTo(2);
    }
}
