package com.gateway.proxy;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ProviderClient;
import com.gateway.provider.RequestDeadline;
import com.gateway.ratelimit.RateLimitService;
import com.gateway.routing.RoutingProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Moves a call along its targets. Retries stay inside one target (the provider layer does them); when a target
 * still fails, is throttled, has an open circuit, or the key has used its share of that provider, the call moves
 * to the next target. It never moves once output has reached the client, or after the request's time budget.
 * Every move is visible: an {@code x-gateway-fallback} header, a metric and a log line.
 */
@Component
class FallbackChain {

    static final String FALLBACK_HEADER = "x-gateway-fallback";

    private static final Logger log = LoggerFactory.getLogger(FallbackChain.class);
    /** Failures another target might not have. Anything else (a bad request, a used-up budget) would fail there too. */
    private static final Set<String> TRIGGERS = Set.of("upstream_error", "upstream_timeout", "provider_rate_limited",
            "provider_quota_protected", "provider_not_configured", "provider_circuit_open", "provider_share_exceeded");

    /** One try of one target. */
    @FunctionalInterface
    interface Attempt<T> {
        T call(ProviderClient provider, ChatRequest request);
    }

    private final RateLimitService rateLimits;
    private final RequestRecorder recorder;
    private final RoutingProperties properties;
    private final MeterRegistry meterRegistry;

    FallbackChain(RateLimitService rateLimits, RequestRecorder recorder, RoutingProperties properties,
                  MeterRegistry meterRegistry) {
        this.rateLimits = rateLimits;
        this.recorder = recorder;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    /** Reserves the key's limits on the first target that admits the request. */
    void admit(ChatExchange exchange) {
        admitFrom(exchange, 0);
    }

    <T> T call(ChatExchange exchange, BooleanSupplier outputSent, Attempt<T> attempt) {
        var deadline = exchange.call().startedAt().plus(properties.requestBudget());
        return RequestDeadline.runBefore(deadline, () -> callInOrder(exchange, outputSent, attempt));
    }

    private <T> T callInOrder(ChatExchange exchange, BooleanSupplier outputSent, Attempt<T> attempt) {
        while (true) {
            try {
                return attempt.call(exchange.target().provider(), exchange.upstreamRequest());
            } catch (GatewayException ex) {
                if (outputSent.getAsBoolean() || RequestDeadline.hasPassed() || !canFallBack(exchange, ex)) {
                    throw ex;
                }
                recorder.release(exchange.call(), ex);
                countFallback(exchange, ex);
                admitFrom(exchange, exchange.position() + 1);
            }
        }
    }

    private void admitFrom(ChatExchange exchange, int firstTarget) {
        for (int index = firstTarget; ; index++) {
            exchange.routeTo(index);
            try {
                exchange.hold(rateLimits.reserve(exchange.call().caller(), exchange.target().provider().name(),
                        exchange.upstreamRequest(), exchange.responseHeaders()));
                announce(exchange);
                return;
            } catch (GatewayException ex) {
                if (!canFallBack(exchange, ex)) {
                    throw ex;
                }
                countFallback(exchange, ex);
            }
        }
    }

    private static boolean canFallBack(ChatExchange exchange, GatewayException ex) {
        return exchange.hasNextTarget() && TRIGGERS.contains(ex.code());
    }

    private void countFallback(ChatExchange exchange, GatewayException ex) {
        var from = exchange.target();
        log.warn("Falling back from {} ({}) after {}", from.model(), from.provider().name(), ex.code());
        meterRegistry.counter("gateway.routing.fallbacks", "provider", from.provider().name(), "reason", ex.code())
                .increment();
    }

    /** ASCII "->" rather than an arrow, because HTTP header values must be ISO-8859-1. */
    private static void announce(ChatExchange exchange) {
        var call = exchange.call();
        if (call.fallbackUsed()) {
            exchange.responseHeaders().accept(FALLBACK_HEADER, call.requestedModel() + "->" + call.model());
        }
    }
}
