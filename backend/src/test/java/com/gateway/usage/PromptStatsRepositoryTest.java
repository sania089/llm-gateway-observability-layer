package com.gateway.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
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

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import({RequestLogRepository.class, PromptStatsRepository.class})
class PromptStatsRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant FROM = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-02T00:00:00Z");

    @Autowired
    private RequestLogRepository logs;

    @Autowired
    private PromptStatsRepository stats;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final UUID keyId = UUID.randomUUID();

    private PricedRequestLog row(Instant at, String prompt, Integer version, int status, int latencyMs,
                                 boolean cacheHit, Long cost) {
        return new PricedRequestLog(new RequestLog(at, keyId, "m", "m", "fake", latencyMs, status, null, null,
                cost == null ? null : 100, false, cacheHit, null, prompt, version), cost, null);
    }

    @Test
    void comparesVersionsCountingErrorsButNotCacheHitsOrDisconnectsInTheAverages() {
        jdbcTemplate.update("INSERT INTO api_keys (id, key_hash, key_prefix, owner, created_at) "
                + "VALUES (?, 'stats-hash', 'gw-abcde', 'o', now())", keyId);
        logs.insertAll(List.of(
                row(FROM, "bot", 1, 200, 100, false, 10L),
                row(FROM, "bot", 1, 200, 300, false, 30L),
                row(FROM, "bot", 1, 200, 1, true, 0L),
                row(FROM, "bot", 1, 502, 9_000, false, null),
                row(FROM, "bot", 1, 499, 9_000, false, null),
                row(FROM, "bot", 2, 429, 5, false, null),
                // Outside the range, another prompt, and no prompt at all.
                row(TO, "bot", 2, 200, 100, false, 10L),
                row(FROM, "other", 1, 200, 100, false, 10L),
                row(FROM, null, null, 200, 100, false, 10L)));

        assertThat(stats.findByVersion("bot", FROM, TO)).containsExactly(
                new PromptVersionStats(1, 5, 1, 0.2, 1, 200.0, 20.0, 100.0),
                new PromptVersionStats(2, 1, 1, 1.0, 0, null, null, null));
        assertThat(stats.findByVersion("unused", FROM, TO)).isEmpty();
    }
}
