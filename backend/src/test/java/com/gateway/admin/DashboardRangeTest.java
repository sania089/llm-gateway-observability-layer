package com.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.gateway.common.error.GatewayException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DashboardRangeTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");
    private static final Duration MAX = Duration.ofDays(90);

    @Test
    void defaultsToTheLast24Hours() {
        var range = DashboardRange.resolve(null, null, MAX, NOW);

        assertThat(range.to()).isEqualTo(NOW);
        assertThat(range.from()).isEqualTo(NOW.minus(Duration.ofHours(24)));
    }

    @Test
    void anOpenEndedFromRunsUpToTheGivenTo() {
        var to = Instant.parse("2026-12-01T00:00:00Z");

        assertThat(DashboardRange.resolve(null, to, MAX, NOW).from()).isEqualTo(to.minus(Duration.ofHours(24)));
    }

    @Test
    void rejectsAnEmptyOrInvertedRange() {
        assertThatThrownBy(() -> DashboardRange.resolve(NOW, NOW, MAX, NOW))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("invalid_date_range"));
        assertThatThrownBy(() -> DashboardRange.resolve(NOW.plusSeconds(1), NOW, MAX, NOW))
                .isInstanceOf(GatewayException.class);
    }

    @Test
    void rejectsARangeLongerThanTheLimit() {
        assertThatThrownBy(() -> DashboardRange.resolve(NOW.minus(Duration.ofDays(91)), NOW, MAX, NOW))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("date_range_too_large"));
        assertThat(DashboardRange.resolve(NOW.minus(MAX), NOW, MAX, NOW).span()).isEqualTo(MAX);
    }

    @Test
    void thePreviousRangeEndsWhereThisOneStarts() {
        var range = DashboardRange.resolve(NOW.minus(Duration.ofHours(6)), NOW, MAX, NOW);

        assertThat(range.previous().to()).isEqualTo(range.from());
        assertThat(range.previous().span()).isEqualTo(range.span());
    }
}
