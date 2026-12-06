package com.gateway.admin;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * rollupInterval is read by the rollup job's {@code @Scheduled} directly. maxRange bounds one dashboard query so
 * a client cannot ask for an unbounded scan.
 */
@Validated
@ConfigurationProperties("gateway.dashboard")
public record DashboardProperties(Duration rollupInterval, Duration maxRange) {

    public DashboardProperties {
        rollupInterval = rollupInterval == null ? Duration.ofMinutes(1) : rollupInterval;
        maxRange = maxRange == null ? Duration.ofDays(90) : maxRange;
    }
}
