package com.gateway.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.gateway.metrics.TestMetrics;
import com.gateway.cost.ModelPricingRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** A known sample through the real pipeline: seeded prices, log writer, Postgres and the cost report. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import({RequestLogRepository.class, CostReportRepository.class, ModelPricingRepository.class})
class CostTrackingIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private RequestLogRepository logRepository;

    @Autowired
    private CostReportRepository reportRepository;

    @Autowired
    private ModelPricingRepository pricingRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final UUID keyId = UUID.randomUUID();

    private RequestLog sample(String at, String provider, String model, int prompt, int completion) {
        return new RequestLog(Instant.parse(at), keyId, model, model, provider, 10, 200,
                prompt, completion, prompt + completion, false, false, null, null, null);
    }

    private RequestLog cacheHit(String at, String provider, String model, int prompt, int completion) {
        return new RequestLog(Instant.parse(at), keyId, model, model, provider, 1, 200,
                prompt, completion, prompt + completion, false, true, null, null, null);
    }

    @Test
    void storesTheNotionalCostOfAKnownSampleAndAggregatesItByDayKeyAndModel() {
        jdbcTemplate.update("INSERT INTO api_keys (id, key_hash, key_prefix, owner, created_at) "
                + "VALUES (?, 'cost-hash', 'gw-abcde', 'o', now())", keyId);
        var writer = new RequestLogWriter(logRepository, pricingRepository,
                new UsageProperties(10, 10, Duration.ofSeconds(1)), new SimpleMeterRegistry(),
                TestMetrics.on(new SimpleMeterRegistry()));

        // $0.30 / $2.50 per 1M: 300 + 1250 = 1550 micro-dollars per request.
        writer.submit(sample("2026-12-01T10:00:00Z", "gemini", "gemini-3.5-flash-lite", 1_000, 500));
        writer.submit(sample("2026-12-01T23:59:59Z", "gemini", "gemini-3.5-flash-lite", 1_000, 500));
        // A repeat served from the cache: it costs nothing and saves another 1550.
        writer.submit(cacheHit("2026-12-01T23:59:59Z", "gemini", "gemini-3.5-flash-lite", 1_000, 500));
        // $0.33 / $0.71 per 1M: 660 + 710 = 1370.
        writer.submit(sample("2026-12-02T00:00:00Z", "groq", "openai/gpt-oss-120b", 2_000, 1_000));
        // 3.8 Flash doubles on 2027-01-01: 750 + 3750 = 4500 before, 9000 after.
        writer.submit(sample("2026-12-31T12:00:00Z", "gemini", "gemini-3.8-flash", 1_000, 1_000));
        writer.submit(sample("2027-01-01T12:00:00Z", "gemini", "gemini-3.8-flash", 1_000, 1_000));
        writer.submit(sample("2027-01-01T13:00:00Z", "gemini", "gemini-unlisted", 10, 10));
        writer.flush();

        var report = reportRepository.findDailyCosts(
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2027-01-02T00:00:00Z"));

        assertThat(report).containsExactly(
                new DailyCost(LocalDate.parse("2026-12-01"), keyId, "gemini-3.5-flash-lite", 3, 3_000, 3_100, 0,
                        1, 1_500, 1_550),
                day("2026-12-02", "openai/gpt-oss-120b", 1, 3_000, 1_370, 0),
                day("2026-12-31", "gemini-3.8-flash", 1, 2_000, 4_500, 0),
                day("2027-01-01", "gemini-3.8-flash", 1, 2_000, 9_000, 0),
                day("2027-01-01", "gemini-unlisted", 1, 20, 0, 1));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT sum(actual_cost_micros) FROM request_logs", Long.class)).isZero();
        // From the start of 2027: the two requests of that day. Another key has spent nothing.
        assertThat(reportRepository.findSpend(keyId, Instant.parse("2027-01-01T00:00:00Z")))
                .isEqualTo(new KeySpend(9_000, 2_020));
        // Cache hits cost nothing and their tokens never reached a provider.
        assertThat(reportRepository.findSpend(keyId, Instant.parse("2026-12-01T00:00:00Z")))
                .isEqualTo(new KeySpend(17_970, 10_020));
        assertThat(reportRepository.findSpend(UUID.randomUUID(), Instant.EPOCH)).isEqualTo(new KeySpend(0, 0));
    }

    private DailyCost day(String date, String model, long requests, long tokens, long cost, long unpriced) {
        return new DailyCost(LocalDate.parse(date), keyId, model, requests, tokens, cost, unpriced, 0, 0, 0);
    }
}
