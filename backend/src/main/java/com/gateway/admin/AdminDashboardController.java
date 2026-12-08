package com.gateway.admin;

import com.gateway.admin.DashboardRepository.Filter;
import com.gateway.admin.DashboardRepository.RequestFilter;
import com.gateway.admin.DashboardResponses.Breakdown;
import com.gateway.admin.DashboardResponses.CacheStats;
import com.gateway.admin.DashboardResponses.ProviderHealth;
import com.gateway.admin.DashboardResponses.RequestPage;
import com.gateway.admin.DashboardResponses.Summary;
import com.gateway.admin.DashboardResponses.TimeSeries;
import com.gateway.auth.AdminAuthorizer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only numbers for the dashboard. Every range is {@code [from, to)} in ISO-8601 (UTC) and defaults to the
 * last 24 hours; aggregates have hour granularity and trail live traffic by up to a rollup interval.
 */
@RestController
@RequestMapping("/admin/v1/dashboard")
@Tag(name = "Dashboard", description = "Usage, cost, latency, cache and provider figures for the dashboard")
class AdminDashboardController {

    private static final String DEFAULT_PAGE_SIZE = "25";
    private static final int MAX_PAGE_SIZE = 100;
    private static final String DEFAULT_BREAKDOWN_SIZE = "20";
    private static final int MAX_BREAKDOWN_SIZE = 100;

    private final AdminAuthorizer adminAuthorizer;
    private final DashboardService service;

    AdminDashboardController(AdminAuthorizer adminAuthorizer, DashboardService service) {
        this.adminAuthorizer = adminAuthorizer;
        this.service = service;
    }

    @GetMapping("/summary")
    @Operation(summary = "Headline KPIs for the range, with the previous equal-length range for comparison")
    Summary summary(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                    @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                    @RequestParam(required = false) String model, @RequestParam(required = false) String provider,
                    @RequestParam(name = "api_key_id", required = false) UUID apiKeyId) {
        adminAuthorizer.requireViewer(authorization);
        return service.summary(service.range(from, to), new Filter(model, provider, apiKeyId));
    }

    @GetMapping("/timeseries")
    @Operation(summary = "Requests, cost, tokens and latency percentiles per hour or day, without gaps")
    TimeSeries timeSeries(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                          @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                          @Parameter(description = "hour or day; default hour for ranges up to 3 days")
                          @RequestParam(required = false) String interval,
                          @RequestParam(required = false) String model,
                          @RequestParam(required = false) String provider,
                          @RequestParam(name = "api_key_id", required = false) UUID apiKeyId) {
        adminAuthorizer.requireViewer(authorization);
        return service.timeSeries(service.range(from, to), DashboardService.parseInterval(interval),
                new Filter(model, provider, apiKeyId));
    }

    @GetMapping("/breakdown")
    @Operation(summary = "KPIs grouped by model, key, provider or prompt, busiest first")
    Breakdown breakdown(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                        @Parameter(description = "model, key, provider or prompt") @RequestParam String dimension,
                        @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                        @RequestParam(defaultValue = DEFAULT_BREAKDOWN_SIZE) @Min(1) @Max(MAX_BREAKDOWN_SIZE)
                        int limit) {
        adminAuthorizer.requireViewer(authorization);
        return service.breakdown(DashboardService.parseBreakdown(dimension), service.range(from, to), limit);
    }

    @GetMapping("/requests")
    @Operation(summary = "Recent requests, newest first, with filters; no prompt or completion text is stored")
    RequestPage requests(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                         @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                         @RequestParam(required = false) String model,
                         @RequestParam(required = false) String provider,
                         @RequestParam(name = "api_key_id", required = false) UUID apiKeyId,
                         @RequestParam(required = false) Integer status,
                         @Parameter(description = "Only failed requests (status 400 and up, except client disconnects)")
                         @RequestParam(name = "errors_only", defaultValue = "false") boolean errorsOnly,
                         @RequestParam(name = "cache_hit", required = false) Boolean cacheHit,
                         @RequestParam(name = "fallback_used", required = false) Boolean fallbackUsed,
                         @RequestParam(required = false) String prompt,
                         @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) @Min(1) @Max(MAX_PAGE_SIZE) int limit,
                         @RequestParam(defaultValue = "0") @Min(0) long offset) {
        adminAuthorizer.requireViewer(authorization);
        var range = service.range(from, to);
        return service.requests(new RequestFilter(range.from(), range.to(), model, provider, apiKeyId, status,
                errorsOnly, cacheHit, fallbackUsed, prompt), limit, offset);
    }

    @GetMapping("/cache")
    @Operation(summary = "Cache hit rate and what the cache saved (provider calls, tokens, notional cost)")
    CacheStats cache(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                     @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        adminAuthorizer.requireViewer(authorization);
        return service.cacheStats(service.range(from, to));
    }

    @GetMapping("/providers")
    @Operation(summary = "Per provider: key configured, circuit state, free-tier quota left, and traffic")
    List<ProviderHealth> providers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
        adminAuthorizer.requireViewer(authorization);
        return service.providerHealth(service.range(from, to));
    }
}
