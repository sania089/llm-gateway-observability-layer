package com.gateway.ratelimit;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.cost.TokenEstimator;
import com.gateway.metrics.GatewayMetrics;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.usage.CostReportRepository;
import io.github.bucket4j.ConsumptionProbe;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Enforces each API key's limits in two steps: {@link #checkRequestRate} for every request, then
 * {@link #reserve} for those that will reach a provider. Reserving the worst case up front keeps parallel
 * requests from overshooting a limit; the {@link Reservation} corrects it to the real usage afterwards.
 *
 * <p>Response headers are handed to a sink as soon as they are known, so rejections carry them too.
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final String HEADER_PREFIX = "x-ratelimit-";
    private static final ChatResponse.Usage NOTHING = new ChatResponse.Usage(0, 0, 0);

    private final TokenBuckets buckets;
    private final QuotaPlanner planner;
    private final QuotaCounterStore counters;
    private final CostReportRepository costReports;
    private final RateLimitProperties properties;
    private final MeterRegistry meterRegistry;
    private final GatewayMetrics metrics;
    private final Clock clock;

    @Autowired
    RateLimitService(TokenBuckets buckets, QuotaPlanner planner, QuotaCounterStore counters,
                     CostReportRepository costReports, RateLimitProperties properties,
                     MeterRegistry meterRegistry, GatewayMetrics metrics) {
        this(buckets, planner, counters, costReports, properties, meterRegistry, metrics, Clock.systemUTC());
    }

    RateLimitService(TokenBuckets buckets, QuotaPlanner planner, QuotaCounterStore counters,
                     CostReportRepository costReports, RateLimitProperties properties,
                     MeterRegistry meterRegistry, GatewayMetrics metrics, Clock clock) {
        this.buckets = buckets;
        this.planner = planner;
        this.counters = counters;
        this.costReports = costReports;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Counts the request against the key's requests per minute, or throws 429. */
    public void checkRequestRate(ApiKeyPrincipal caller, BiConsumer<String, String> headers) {
        Integer limit = caller.limits().requestsPerMinute();
        if (limit == null) {
            return;
        }
        try {
            consume(caller, TokenBuckets.Kind.REQUESTS, limit, 1, headers);
        } catch (LimiterUnavailableException ex) {
            onUnavailable(ex);
        }
    }

    /**
     * Holds the request's worst case (estimated prompt plus {@code max_tokens}) against the key's tokens per
     * minute, budgets and provider share, or throws 429. {@code request} must already have {@code max_tokens}.
     */
    public Reservation reserve(ApiKeyPrincipal caller, String provider, ChatRequest request,
                               BiConsumer<String, String> headers) {
        int prompt = TokenEstimator.estimate(request.inputCharacters());
        var worstCase = new ChatResponse.Usage(prompt, request.maxTokens(), prompt + request.maxTokens());
        var plan = planner.plan(caller, provider, request.model(), worstCase);
        Integer tokensPerMinute = caller.limits().tokensPerMinute();
        if (tokensPerMinute == null && plan.counters().isEmpty()) {
            return Reservation.NONE;
        }
        var held = new Held(caller, plan, tokensPerMinute, worstCase.totalTokens());
        try {
            if (tokensPerMinute != null) {
                consumeTokens(caller, tokensPerMinute, worstCase.totalTokens(), headers);
            }
            holdQuota(held);
            return held;
        } catch (LimiterUnavailableException ex) {
            onUnavailable(ex);
            return Reservation.NONE;
        }
    }

    private void consumeTokens(ApiKeyPrincipal caller, int limit, int tokens,
                               BiConsumer<String, String> headers) {
        // More than a full bucket can never succeed, so there is no time to suggest retrying after.
        if (tokens > limit) {
            throw rejected(caller, "tokens_per_minute", "request_exceeds_token_limit",
                    "The request may use " + tokens + " tokens, over this key's limit of " + limit
                            + " per minute; lower max_tokens or shorten the prompt", null);
        }
        consume(caller, TokenBuckets.Kind.TOKENS, limit, tokens, headers);
    }

    private void consume(ApiKeyPrincipal caller, TokenBuckets.Kind kind, long limit, long amount,
                         BiConsumer<String, String> headers) {
        var probe = buckets.tryConsume(caller.id(), kind, limit, amount);
        writeHeaders(kind, limit, probe, headers);
        if (!probe.isConsumed()) {
            throw rejected(caller, kind.label() + "_per_minute", "rate_limit_exceeded",
                    "Rate limit exceeded: " + limit + " " + kind.label() + " per minute",
                    Duration.ofNanos(probe.getNanosToWaitForRefill()));
        }
    }

    private static void writeHeaders(TokenBuckets.Kind kind, long limit, ConsumptionProbe probe,
                                     BiConsumer<String, String> headers) {
        // Rounded up, so a client that waits this long really finds a full bucket.
        long resetSeconds = Duration.ofNanos(probe.getNanosToWaitForReset()).plusSeconds(1).minusNanos(1)
                .toSeconds();
        headers.accept(HEADER_PREFIX + "limit-" + kind.label(), Long.toString(limit));
        headers.accept(HEADER_PREFIX + "remaining-" + kind.label(),
                Long.toString(Math.max(0, probe.getRemainingTokens())));
        headers.accept(HEADER_PREFIX + "reset-" + kind.label(), resetSeconds + "s");
    }

    /** Holds the day and month counters; on rejection the tokens already taken are given back. */
    private void holdQuota(Held held) {
        rebuildLostBudgets(held.caller, held.plan);
        var full = counters.reserve(held.plan.counters());
        if (full.isEmpty()) {
            return;
        }
        held.returnTokens(held.heldTokens);
        var type = full.get().type();
        throw rejected(held.caller, type.label(), type.errorCode(), type.message(),
                Duration.between(clock.instant(), full.get().resetsAt()));
    }

    /** A budget counter is missing when its window is new or Redis lost it; the request log knows which. */
    private void rebuildLostBudgets(ApiKeyPrincipal caller, QuotaPlan plan) {
        var budgets = plan.counters().stream().filter(counter -> counter.loggedSince().isPresent()).toList();
        for (var counter : counters.findMissing(budgets)) {
            Instant since = counter.loggedSince().orElseThrow();
            var spend = costReports.findSpend(caller.id(), since);
            counters.initialize(counter, counter.type().unit() == QuotaLimit.Unit.COST_MICROS
                    ? spend.notionalCostMicros()
                    : spend.totalTokens());
        }
    }

    private GatewayException rejected(ApiKeyPrincipal caller, String limit, String code, String message,
                                      Duration retryAfter) {
        metrics.rateLimitRejection(caller.id(), limit);
        return new GatewayException(HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", code, message,
                false, retryAfter);
    }

    /** Returns normally when the policy is to let the request through. */
    private void onUnavailable(LimiterUnavailableException ex) {
        recordUnavailable(ex);
        if (properties.onRedisError() == RateLimitProperties.RedisErrorPolicy.REJECT) {
            throw new GatewayException(HttpStatus.SERVICE_UNAVAILABLE, "server_error",
                    "rate_limiter_unavailable", "Rate limits cannot be checked right now; retry shortly");
        }
    }

    private void recordUnavailable(LimiterUnavailableException ex) {
        meterRegistry.counter("gateway.ratelimit.errors").increment();
        log.warn("Rate limiter unavailable: {}", ex.getCause().getClass().getSimpleName());
    }

    private final class Held implements Reservation {

        private final ApiKeyPrincipal caller;
        private final QuotaPlan plan;
        private final Integer tokensPerMinute;
        private final int heldTokens;

        private Held(ApiKeyPrincipal caller, QuotaPlan plan, Integer tokensPerMinute, int heldTokens) {
            this.caller = caller;
            this.plan = plan;
            this.tokensPerMinute = tokensPerMinute;
            this.heldTokens = heldTokens;
        }

        @Override
        public void settle(ChatResponse.Usage used) {
            correct(used, 1);
        }

        @Override
        public void cancel() {
            correct(NOTHING, 0);
        }

        // If this fails the worst case stays held, which errs on the side of the limit.
        private void correct(ChatResponse.Usage used, long requests) {
            try {
                returnTokens((long) heldTokens - used.totalTokens());
                counters.adjust(plan.counters(), plan.corrections(used, requests));
            } catch (LimiterUnavailableException ex) {
                recordUnavailable(ex);
            }
        }

        /** A negative amount takes more, when the request used more than was held. */
        private void returnTokens(long amount) {
            if (tokensPerMinute != null) {
                buckets.adjust(caller.id(), TokenBuckets.Kind.TOKENS, tokensPerMinute, -amount);
            }
        }
    }
}
