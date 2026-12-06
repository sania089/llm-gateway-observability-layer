package com.gateway.admin;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps {@code request_rollups_hourly} current. Each run recomputes from one hour before the newest rolled-up hour
 * (so a log written late still lands) up to now. Recomputing is an idempotent upsert, so a missed run, a restart
 * or several instances running at once are all harmless.
 */
@Component
class RollupJob {

    private static final Logger log = LoggerFactory.getLogger(RollupJob.class);
    private static final Duration OVERLAP = Duration.ofHours(1);

    private final DashboardRepository repository;
    private final Clock clock;
    private final Counter failures;

    @Autowired
    RollupJob(DashboardRepository repository, MeterRegistry meterRegistry) {
        this(repository, meterRegistry, Clock.systemUTC());
    }

    RollupJob(DashboardRepository repository, MeterRegistry meterRegistry, Clock clock) {
        this.repository = repository;
        this.clock = clock;
        this.failures = Counter.builder("gateway.dashboard.rollup.failures").register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${gateway.dashboard.rollup-interval:1m}")
    void run() {
        try {
            refresh();
        } catch (DataAccessException ex) {
            failures.increment();
            log.error("Hourly rollup failed; the dashboard keeps serving the last rolled-up data", ex);
        }
    }

    /** Returns the number of rollup rows written. */
    int refresh() {
        Instant resume = repository.rollupResumePoint();
        if (resume == null) {
            return 0; // no logs yet
        }
        Instant from = resume.minus(OVERLAP).truncatedTo(ChronoUnit.HOURS);
        // Up to the end of the current hour, so the in-progress hour is included.
        Instant to = clock.instant().truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
        return repository.refreshRollups(from, to);
    }
}
