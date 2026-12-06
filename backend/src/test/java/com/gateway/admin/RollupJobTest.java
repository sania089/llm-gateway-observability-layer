package com.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class RollupJobTest {

    private final DashboardRepository repository = mock(DashboardRepository.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-06T12:34:56Z"), ZoneOffset.UTC);
    private final RollupJob job = new RollupJob(repository, meters, clock);

    @Test
    void doesNothingBeforeTheFirstLog() {
        when(repository.rollupResumePoint()).thenReturn(null);

        assertThat(job.refresh()).isZero();
        verify(repository, never()).refreshRollups(any(), any());
    }

    @Test
    void recomputesFromTheHourBeforeTheNewestRollupThroughTheEndOfTheCurrentHour() {
        when(repository.rollupResumePoint()).thenReturn(Instant.parse("2026-12-06T10:00:00Z"));
        when(repository.refreshRollups(any(), any())).thenReturn(7);

        assertThat(job.refresh()).isEqualTo(7);
        verify(repository).refreshRollups(Instant.parse("2026-12-06T09:00:00Z"),
                Instant.parse("2026-12-06T13:00:00Z"));
    }

    @Test
    void aFailedRunIsCountedAndDoesNotPropagate() {
        when(repository.rollupResumePoint()).thenThrow(new DataAccessResourceFailureException("db down"));

        job.run();

        assertThat(meters.get("gateway.dashboard.rollup.failures").counter().count()).isEqualTo(1.0);
    }
}
