package com.gateway.ratelimit;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.cost.ModelPricingRepository;
import com.gateway.cost.PriceBook;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.compat.ProvidersProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Works out which counters a request must fit into: the key's budgets (UTC day and calendar month) and its
 * share of the provider's daily free-tier quota (the day in the provider's reset zone).
 */
@Component
class QuotaPlanner {

    private static final String BUDGET_PREFIX = "gw:v1:budget:";
    private static final String SHARE_PREFIX = "gw:v1:share:";
    private static final int UNRESTRICTED_PERCENT = 100;

    private final ProvidersProperties providers;
    private final RateLimitProperties properties;
    private final ModelPricingRepository pricingRepository;
    private final Clock clock;

    @Autowired
    QuotaPlanner(ProvidersProperties providers, RateLimitProperties properties,
                 ModelPricingRepository pricingRepository) {
        this(providers, properties, pricingRepository, Clock.systemUTC());
    }

    QuotaPlanner(ProvidersProperties providers, RateLimitProperties properties,
                 ModelPricingRepository pricingRepository, Clock clock) {
        this.providers = providers;
        this.properties = properties;
        this.pricingRepository = pricingRepository;
        this.clock = clock;
    }

    /** {@code worstCase} is the most the request could consume. */
    QuotaPlan plan(ApiKeyPrincipal caller, String provider, String model, ChatResponse.Usage worstCase) {
        var now = clock.instant();
        var limits = caller.limits();
        boolean hasCostBudget = limits.dailyBudgetMicros() != null || limits.monthlyBudgetMicros() != null;
        var prices = hasCostBudget ? pricingRepository.loadPriceBook() : new PriceBook(List.of());
        var counters = new ArrayList<QuotaCounter>();
        if (hasCostBudget) {
            long cost = reservedCost(prices, provider, model, now, worstCase);
            addBudgets(counters, caller, "cost", now, cost,
                    QuotaLimit.DAILY_BUDGET, limits.dailyBudgetMicros(),
                    QuotaLimit.MONTHLY_BUDGET, limits.monthlyBudgetMicros());
        }
        addBudgets(counters, caller, "tokens", now, worstCase.totalTokens(),
                QuotaLimit.DAILY_TOKEN_BUDGET, limits.dailyTokenBudget(),
                QuotaLimit.MONTHLY_TOKEN_BUDGET, limits.monthlyTokenBudget());
        addProviderShare(counters, caller, provider, now, worstCase.totalTokens());
        return new QuotaPlan(counters, prices, provider, model, now);
    }

    /** A cost budget cannot be enforced on a model without a price, so such a request is refused. */
    private static long reservedCost(PriceBook prices, String provider, String model, Instant now,
                                     ChatResponse.Usage worstCase) {
        return prices.costMicros(provider, model, now, worstCase.promptTokens(), worstCase.completionTokens())
                .orElseThrow(() -> new GatewayException(HttpStatus.FORBIDDEN, "invalid_request_error",
                        "model_not_priced", "This API key has a cost budget, and the model '" + model
                        + "' has no price to count against it"));
    }

    private static void addBudgets(List<QuotaCounter> counters, ApiKeyPrincipal caller, String measure,
                                   Instant now, long amount, QuotaLimit dailyType, Long dailyLimit,
                                   QuotaLimit monthlyType, Long monthlyLimit) {
        String prefix = BUDGET_PREFIX + caller.id() + ":" + measure;
        var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        var firstOfMonth = today.with(TemporalAdjusters.firstDayOfMonth());
        budget(dailyType, prefix + ":day:" + today, dailyLimit, amount, today, today.plusDays(1))
                .ifPresent(counters::add);
        budget(monthlyType, prefix + ":month:" + firstOfMonth, monthlyLimit, amount,
                firstOfMonth, firstOfMonth.plusMonths(1))
                .ifPresent(counters::add);
    }

    private static Optional<QuotaCounter> budget(QuotaLimit type, String key, Long limit, long amount,
                                                 LocalDate from, LocalDate until) {
        return Optional.ofNullable(limit).map(max -> new QuotaCounter(type, key, max, amount,
                startOf(until, ZoneOffset.UTC), Optional.of(startOf(from, ZoneOffset.UTC))));
    }

    private void addProviderShare(List<QuotaCounter> counters, ApiKeyPrincipal caller, String provider,
                                  Instant now, long tokens) {
        int percent = Objects.requireNonNullElse(
                caller.limits().providerSharePercent(), properties.defaultProviderSharePercent());
        if (percent >= UNRESTRICTED_PERCENT) {
            return;
        }
        var quota = providers.providers().get(provider).quota();
        var today = LocalDate.ofInstant(now, quota.resetZone());
        var resetsAt = startOf(today.plusDays(1), quota.resetZone());
        String prefix = SHARE_PREFIX + caller.id() + ":" + provider + ":";
        share(QuotaLimit.PROVIDER_REQUEST_SHARE, prefix + "requests:" + today, quota.requestsPerDay(),
                percent, 1, resetsAt).ifPresent(counters::add);
        share(QuotaLimit.PROVIDER_TOKEN_SHARE, prefix + "tokens:" + today, quota.tokensPerDay(),
                percent, tokens, resetsAt).ifPresent(counters::add);
    }

    /** Empty when the provider's quota is unknown (0), because there is nothing to take a share of. */
    private static Optional<QuotaCounter> share(QuotaLimit type, String key, long providerQuota, int percent,
                                                long amount, Instant resetsAt) {
        if (providerQuota <= 0) {
            return Optional.empty();
        }
        long limit = Math.max(1, providerQuota * percent / UNRESTRICTED_PERCENT);
        return Optional.of(new QuotaCounter(type, key, limit, amount, resetsAt, Optional.empty()));
    }

    private static Instant startOf(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant();
    }
}
