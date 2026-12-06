package com.gateway.admin;

import com.gateway.admin.DashboardRepository.Dimension;
import com.gateway.admin.DashboardRepository.Filter;
import com.gateway.admin.DashboardRepository.RequestFilter;
import com.gateway.admin.DashboardResponses.Breakdown;
import com.gateway.admin.DashboardResponses.BreakdownRow;
import com.gateway.admin.DashboardResponses.CacheStats;
import com.gateway.admin.DashboardResponses.ProviderHealth;
import com.gateway.admin.DashboardResponses.RequestPage;
import com.gateway.admin.DashboardResponses.Summary;
import com.gateway.admin.DashboardResponses.TimePoint;
import com.gateway.admin.DashboardResponses.TimeSeries;
import com.gateway.cache.CacheProperties;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.provider.compat.ProvidersProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Turns rollup and log queries into the figures the dashboard shows. */
@Service
class DashboardService {

    /** Up to this long a range is charted per hour, beyond it per day. */
    private static final Duration HOURLY_UP_TO = Duration.ofDays(3);

    enum Interval {
        HOUR(Dimension.HOUR, ChronoUnit.HOURS), DAY(Dimension.DAY, ChronoUnit.DAYS);

        private final Dimension dimension;
        private final ChronoUnit unit;

        Interval(Dimension dimension, ChronoUnit unit) {
            this.dimension = dimension;
            this.unit = unit;
        }

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    enum BreakdownBy {
        MODEL(Dimension.MODEL), KEY(Dimension.KEY), PROVIDER(Dimension.PROVIDER), PROMPT(null);

        private final Dimension dimension;

        BreakdownBy(Dimension dimension) {
            this.dimension = dimension;
        }

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final String NO_PROVIDER = "none";

    private final DashboardRepository repository;
    private final DashboardProperties properties;
    private final ProvidersProperties providers;
    private final CircuitBreakerRegistry circuitBreakers;
    private final ProviderQuotaTracker quotaTracker;
    private final CacheProperties cacheProperties;
    private final Clock clock;

    @Autowired
    DashboardService(DashboardRepository repository, DashboardProperties properties, ProvidersProperties providers,
                     CircuitBreakerRegistry circuitBreakers, ProviderQuotaTracker quotaTracker,
                     CacheProperties cacheProperties) {
        this(repository, properties, providers, circuitBreakers, quotaTracker, cacheProperties, Clock.systemUTC());
    }

    DashboardService(DashboardRepository repository, DashboardProperties properties, ProvidersProperties providers,
                     CircuitBreakerRegistry circuitBreakers, ProviderQuotaTracker quotaTracker,
                     CacheProperties cacheProperties, Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.providers = providers;
        this.circuitBreakers = circuitBreakers;
        this.quotaTracker = quotaTracker;
        this.cacheProperties = cacheProperties;
        this.clock = clock;
    }

    DashboardRange range(Instant from, Instant to) {
        return DashboardRange.resolve(from, to, properties.maxRange(), clock.instant());
    }

    Summary summary(DashboardRange range, Filter filter) {
        return new Summary(range.from(), range.to(), total(range, filter), total(range.previous(), filter));
    }

    TimeSeries timeSeries(DashboardRange range, Interval requested, Filter filter) {
        Interval interval = requested != null ? requested
                : range.span().compareTo(HOURLY_UP_TO) <= 0 ? Interval.HOUR : Interval.DAY;
        var byTime = new HashMap<String, Aggregate>();
        repository.aggregate(interval.dimension, range.from(), range.to(), filter)
                .forEach(aggregate -> byTime.put(aggregate.group(), aggregate));
        var points = new ArrayList<TimePoint>();
        for (Instant t = range.from().truncatedTo(interval.unit); t.isBefore(range.to());
             t = t.plus(1, interval.unit)) {
            points.add(new TimePoint(t, Kpis.of(byTime.getOrDefault(t.toString(), Aggregate.empty(t.toString())))));
        }
        return new TimeSeries(range.from(), range.to(), interval.label(), points);
    }

    Breakdown breakdown(BreakdownBy by, DashboardRange range, int limit) {
        List<Aggregate> aggregates = by == BreakdownBy.PROMPT
                ? repository.aggregateByPrompt(range.from(), range.to())
                : repository.aggregate(by.dimension, range.from(), range.to(), Filter.NONE);
        var top = aggregates.stream()
                .sorted(Comparator.comparingLong(Aggregate::requests).reversed()
                        .thenComparing(Aggregate::group))
                .limit(limit)
                .toList();
        Map<String, String> owners = by == BreakdownBy.KEY
                ? repository.keyOwners(top.stream().map(Aggregate::group).toList()) : Map.of();
        var rows = top.stream().map(aggregate -> {
            String key = aggregate.group().isEmpty() ? NO_PROVIDER : aggregate.group();
            return new BreakdownRow(key, owners.getOrDefault(key, key), Kpis.of(aggregate));
        }).toList();
        return new Breakdown(by.label(), range.from(), range.to(), rows);
    }

    CacheStats cacheStats(DashboardRange range) {
        Aggregate all = totalAggregate(range, Filter.NONE);
        var byModel = repository.aggregate(Dimension.MODEL, range.from(), range.to(), Filter.NONE).stream()
                .filter(aggregate -> aggregate.cacheHits() > 0)
                .sorted(Comparator.comparingLong(Aggregate::cacheHits).reversed())
                .map(aggregate -> new BreakdownRow(aggregate.group(), aggregate.group(), Kpis.of(aggregate)))
                .toList();
        return new CacheStats(range.from(), range.to(), cacheProperties.enabled(),
                cacheProperties.defaultTtl().toSeconds(), all.requests(), all.cacheHits(), all.cacheHitRate(),
                all.savedTokens(), all.savedCostMicros(), byModel);
    }

    List<ProviderHealth> providerHealth(DashboardRange range) {
        Map<String, Aggregate> traffic = new HashMap<>();
        repository.aggregate(Dimension.PROVIDER, range.from(), range.to(), Filter.NONE)
                .forEach(aggregate -> traffic.put(aggregate.group(), aggregate));
        var health = new ArrayList<ProviderHealth>();
        new TreeMap<>(providers.providers()).forEach((name, config) -> {
            var breaker = circuitBreakers.find(name);
            Float failureRate = breaker.map(b -> b.getMetrics().getFailureRate()).filter(rate -> rate >= 0)
                    .orElse(null);
            health.add(new ProviderHealth(name,
                    config.apiKey() != null && !config.apiKey().isBlank(),
                    breaker.map(b -> b.getState().name()).orElse(CircuitBreaker.State.CLOSED.name()),
                    failureRate, quotaTracker.status(name),
                    Kpis.of(traffic.getOrDefault(name, Aggregate.empty(name)))));
        });
        return health;
    }

    RequestPage requests(RequestFilter filter, int limit, long offset) {
        var rows = repository.findRequests(filter, limit, offset);
        boolean hasMore = rows.size() > limit;
        return new RequestPage(hasMore ? rows.subList(0, limit) : rows, limit, offset, hasMore);
    }

    static Interval parseInterval(String value) {
        return value == null ? null : parse(Interval.class, value, "interval");
    }

    static BreakdownBy parseBreakdown(String value) {
        return parse(BreakdownBy.class, value, "dimension");
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String parameter) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", "invalid_" + parameter,
                    "Unknown " + parameter + " '" + value + "'");
        }
    }

    private Kpis total(DashboardRange range, Filter filter) {
        return Kpis.of(totalAggregate(range, filter));
    }

    private Aggregate totalAggregate(DashboardRange range, Filter filter) {
        var rows = repository.aggregate(Dimension.ALL, range.from(), range.to(), filter);
        return rows.isEmpty() ? Aggregate.empty("all") : rows.getFirst();
    }
}
