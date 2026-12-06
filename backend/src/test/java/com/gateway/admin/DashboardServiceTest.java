package com.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.gateway.admin.DashboardRepository.Dimension;
import com.gateway.admin.DashboardRepository.Filter;
import com.gateway.admin.DashboardRepository.RequestFilter;
import com.gateway.admin.DashboardService.BreakdownBy;
import com.gateway.admin.DashboardService.Interval;
import com.gateway.cache.CacheProperties;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.compat.ProviderProperties;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.provider.compat.ProviderQuotaTracker.QuotaStatus;
import com.gateway.provider.compat.ProvidersProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DashboardServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:30:00Z");

    private final DashboardRepository repository = mock(DashboardRepository.class);
    private final ProviderQuotaTracker quotaTracker = mock(ProviderQuotaTracker.class);
    private final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.ofDefaults());
    private final ProvidersProperties providers = new ProvidersProperties(Map.of(
            "groq", new ProviderProperties("http://x", "", Duration.ofSeconds(1), Duration.ofSeconds(1),
                    List.of("llama-")),
            "gemini", new ProviderProperties("http://x", "key", Duration.ofSeconds(1), Duration.ofSeconds(1),
                    List.of("gemini-"))));
    private final DashboardService service = new DashboardService(repository,
            new DashboardProperties(null, null), providers, breakers, quotaTracker,
            new CacheProperties(true, Duration.ofHours(1), 1000), Clock.fixed(NOW, ZoneOffset.UTC));

    private static Aggregate agg(String group, long requests, long errors, long cacheHits) {
        return new Aggregate(group, requests, errors, cacheHits, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                new long[LatencyHistogram.BUCKETS]);
    }

    private DashboardRange range(String from, String to) {
        return service.range(Instant.parse(from), Instant.parse(to));
    }

    @Test
    void summaryCarriesTheCurrentAndThePreviousRange() {
        var range = range("2026-12-06T10:00:00Z", "2026-12-06T12:00:00Z");
        when(repository.aggregate(Dimension.ALL, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg("all", 10, 2, 5)));
        when(repository.aggregate(Dimension.ALL, range.previous().from(), range.previous().to(), Filter.NONE))
                .thenReturn(List.of(agg("all", 8, 0, 0)));

        var summary = service.summary(range, Filter.NONE);

        assertThat(summary.current().requests()).isEqualTo(10);
        assertThat(summary.current().errorRate()).isEqualTo(0.2);
        assertThat(summary.current().cacheHitRate()).isEqualTo(0.5);
        assertThat(summary.previous().requests()).isEqualTo(8);
    }

    @Test
    void summaryOfAnEmptyRangeIsAllZeros() {
        when(repository.aggregate(any(), any(), any(), any())).thenReturn(List.of());

        var kpis = service.summary(range("2026-12-06T10:00:00Z", "2026-12-06T12:00:00Z"), Filter.NONE).current();

        assertThat(kpis.requests()).isZero();
        assertThat(kpis.errorRate()).isZero();
        assertThat(kpis.p95LatencyMs()).isNull();
    }

    @Test
    void timeSeriesHasAPointForEveryHourIncludingEmptyOnes() {
        var range = range("2026-12-06T09:30:00Z", "2026-12-06T12:00:00Z");
        when(repository.aggregate(Dimension.HOUR, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg("2026-12-06T09:00:00Z", 3, 0, 0), agg("2026-12-06T11:00:00Z", 4, 1, 0)));

        var series = service.timeSeries(range, null, Filter.NONE);

        assertThat(series.interval()).isEqualTo("hour");
        assertThat(series.points()).extracting(DashboardResponses.TimePoint::time).containsExactly(
                Instant.parse("2026-12-06T09:00:00Z"), Instant.parse("2026-12-06T10:00:00Z"),
                Instant.parse("2026-12-06T11:00:00Z"));
        assertThat(series.points()).extracting(point -> point.kpis().requests()).containsExactly(3L, 0L, 4L);
    }

    @Test
    void timeSeriesSwitchesToDaysForLongRangesUnlessToldOtherwise() {
        var week = range("2026-11-29T00:00:00Z", "2026-12-06T00:00:00Z");
        when(repository.aggregate(any(), any(), any(), any())).thenReturn(List.of());

        assertThat(service.timeSeries(week, null, Filter.NONE).points()).hasSize(7);
        assertThat(service.timeSeries(week, Interval.HOUR, Filter.NONE).points()).hasSize(7 * 24);
    }

    @Test
    void breakdownListsTheBusiestFirstAndNamesKeysByOwner() {
        var range = range("2026-12-05T00:00:00Z", "2026-12-06T00:00:00Z");
        var busy = UUID.randomUUID().toString();
        var quiet = UUID.randomUUID().toString();
        when(repository.aggregate(Dimension.KEY, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg(quiet, 1, 0, 0), agg(busy, 9, 0, 0)));
        when(repository.keyOwners(List.of(busy))).thenReturn(Map.of(busy, "alice"));

        var breakdown = service.breakdown(BreakdownBy.KEY, range, 1);

        assertThat(breakdown.rows()).singleElement().satisfies(row -> {
            assertThat(row.key()).isEqualTo(busy);
            assertThat(row.label()).isEqualTo("alice");
            assertThat(row.kpis().requests()).isEqualTo(9);
        });
    }

    @Test
    void breakdownByPromptReadsTheRawLogs() {
        var range = range("2026-12-05T00:00:00Z", "2026-12-06T00:00:00Z");
        when(repository.aggregateByPrompt(range.from(), range.to())).thenReturn(List.of(agg("support-bot", 2, 0, 0)));

        assertThat(service.breakdown(BreakdownBy.PROMPT, range, 10).rows())
                .extracting(DashboardResponses.BreakdownRow::label).containsExactly("support-bot");
    }

    @Test
    void breakdownNamesRequestsThatNeverReachedAProvider() {
        var range = range("2026-12-05T00:00:00Z", "2026-12-06T00:00:00Z");
        when(repository.aggregate(Dimension.PROVIDER, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg("", 2, 2, 0)));

        assertThat(service.breakdown(BreakdownBy.PROVIDER, range, 10).rows())
                .extracting(DashboardResponses.BreakdownRow::key).containsExactly("none");
    }

    @Test
    void cacheStatsShowOnlyModelsThatHadHits() {
        var range = range("2026-12-05T00:00:00Z", "2026-12-06T00:00:00Z");
        when(repository.aggregate(Dimension.ALL, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg("all", 10, 0, 4)));
        when(repository.aggregate(Dimension.MODEL, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg("a", 5, 0, 4), agg("b", 5, 0, 0)));

        var stats = service.cacheStats(range);

        assertThat(stats.hits()).isEqualTo(4);
        assertThat(stats.hitRate()).isEqualTo(0.4);
        assertThat(stats.enabled()).isTrue();
        assertThat(stats.defaultTtlSeconds()).isEqualTo(3600);
        assertThat(stats.byModel()).extracting(DashboardResponses.BreakdownRow::key).containsExactly("a");
    }

    @Test
    void providerHealthCombinesKeyCircuitQuotaAndTraffic() {
        var range = range("2026-12-05T00:00:00Z", "2026-12-06T00:00:00Z");
        breakers.circuitBreaker("groq").transitionToOpenState();
        when(repository.aggregate(Dimension.PROVIDER, range.from(), range.to(), Filter.NONE))
                .thenReturn(List.of(agg("gemini", 7, 1, 0)));
        var quota = List.of(new QuotaStatus("requests", "day", 500, 480L));
        when(quotaTracker.status("gemini")).thenReturn(quota);
        when(quotaTracker.status("groq")).thenReturn(List.of());

        var health = service.providerHealth(range);

        assertThat(health).extracting(DashboardResponses.ProviderHealth::name).containsExactly("gemini", "groq");
        var gemini = health.get(0);
        assertThat(gemini.configured()).isTrue();
        assertThat(gemini.circuitState()).isEqualTo("CLOSED");
        assertThat(gemini.failureRate()).isNull();
        assertThat(gemini.quotas()).isEqualTo(quota);
        assertThat(gemini.traffic().requests()).isEqualTo(7);
        var groq = health.get(1);
        assertThat(groq.configured()).isFalse();
        assertThat(groq.circuitState()).isEqualTo("OPEN");
        assertThat(groq.traffic().requests()).isZero();
    }

    @Test
    void aRequestPageReportsWhetherMoreFollowAndDropsTheProbeRow() {
        var filter = new RequestFilter(Instant.EPOCH, NOW, null, null, null, null, false, null, null, null);
        var row = new RequestRecord(1, NOW, UUID.randomUUID(), "o", "gw-abc", "m", "m", "p", 200, 5, null, null,
                null, false, false, false, null, null, null, null, null);
        when(repository.findRequests(eq(filter), eq(2), eq(0L))).thenReturn(List.of(row, row, row));
        when(repository.findRequests(eq(filter), eq(2), eq(2L))).thenReturn(List.of(row));

        assertThat(service.requests(filter, 2, 0).items()).hasSize(2);
        assertThat(service.requests(filter, 2, 0).hasMore()).isTrue();
        assertThat(service.requests(filter, 2, 2).hasMore()).isFalse();
    }

    @Test
    void rejectsAnUnknownIntervalOrDimension() {
        assertThat(DashboardService.parseInterval(null)).isNull();
        assertThat(DashboardService.parseInterval("DAY")).isEqualTo(Interval.DAY);
        assertThatThrownBy(() -> DashboardService.parseInterval("week")).isInstanceOf(GatewayException.class);
        assertThat(DashboardService.parseBreakdown("model")).isEqualTo(BreakdownBy.MODEL);
        assertThatThrownBy(() -> DashboardService.parseBreakdown("colour"))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("invalid_dimension"));
    }
}
