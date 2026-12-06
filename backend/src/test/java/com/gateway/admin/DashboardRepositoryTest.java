package com.gateway.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.gateway.admin.DashboardRepository.Dimension;
import com.gateway.admin.DashboardRepository.Filter;
import com.gateway.admin.DashboardRepository.RequestFilter;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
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

/** Runs the real SQL against Postgres; skipped automatically when Docker is unavailable. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(DashboardRepository.class)
class DashboardRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant FROM = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-01T12:00:00Z");

    @Autowired
    private DashboardRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final UUID keyA = UUID.randomUUID();
    private final UUID keyB = UUID.randomUUID();

    @BeforeEach
    void seed() {
        key(keyA, "alice");
        key(keyB, "bob");
        // Hour 10:00
        log(keyA, "m1", "m1", "gemini", "2026-12-01T10:05:00Z", 200, 100, 10, 20, 30, false, false, 300L, 0L, null);
        log(keyA, "m1", "m1", "gemini", "2026-12-01T10:30:00Z", 200, 300, 10, 10, 20, false, false, 200L, 0L, null);
        log(keyA, "m1", "m1", "gemini", "2026-12-01T10:40:00Z", 200, 2, null, null, 30, true, false, 0L, 300L, null);
        log(keyA, "m1", "m1", "gemini", "2026-12-01T10:50:00Z", 200, 120, 1, 1, 2, false, false, 5L, 0L, "bot");
        // Hour 11:00: m1 failed over to m2 on groq
        log(keyA, "m1", "m2", "groq", "2026-12-01T11:10:00Z", 200, 60, 5, 5, 10, false, true, 50L, 0L, null);
        log(keyB, "m2", "m2", "groq", "2026-12-01T11:20:00Z", 502, 9000, null, null, null, false, false, null, 0L, null);
        log(keyB, "m2", "m2", "groq", "2026-12-01T11:25:00Z", 499, 50, null, null, null, false, false, null, 0L, null);
        // Outside the range.
        log(keyA, "m1", "m1", "gemini", "2026-12-01T12:00:00Z", 200, 100, 1, 1, 2, false, false, 1L, 0L, null);
    }

    private void key(UUID id, String owner) {
        jdbcTemplate.update("INSERT INTO api_keys (id, key_hash, key_prefix, owner, created_at) "
                + "VALUES (?, ?, 'gw-abcde', ?, now())", id, id.toString(), owner);
    }

    private void log(UUID key, String requested, String model, String provider, String at, int status, int latency,
                     Integer prompt, Integer completion, Integer total, boolean cacheHit, boolean fallback,
                     Long cost, Long saved, String promptName) {
        jdbcTemplate.update("""
                INSERT INTO request_logs (created_at, api_key_id, requested_model, model, provider, latency_ms,
                    status, prompt_tokens, completion_tokens, total_tokens, cache_hit, fallback_used,
                    notional_cost_micros, saved_cost_micros, prompt_name, prompt_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                OffsetDateTime.parse(at), key, requested, model, provider, latency, status, prompt, completion,
                total, cacheHit, fallback, cost, saved, promptName, promptName == null ? null : 1);
    }

    private Aggregate total(Filter filter) {
        return repository.aggregate(Dimension.ALL, FROM, TO, filter).getFirst();
    }

    @Test
    void rollsUpEveryFigureOverTheWholeRange() {
        repository.refreshRollups(FROM, TO.plusSeconds(3600));

        var all = total(Filter.NONE);

        assertThat(all.requests()).isEqualTo(7);
        assertThat(all.errors()).as("a 502 is an error, a 499 client disconnect is not").isEqualTo(1);
        assertThat(all.cacheHits()).isEqualTo(1);
        assertThat(all.fallbacks()).isEqualTo(1);
        assertThat(all.promptTokens()).isEqualTo(26);
        assertThat(all.completionTokens()).isEqualTo(36);
        assertThat(all.totalTokens()).as("cache hits are not counted as spent tokens").isEqualTo(62);
        assertThat(all.notionalCostMicros()).isEqualTo(555);
        assertThat(all.savedTokens()).isEqualTo(30);
        assertThat(all.savedCostMicros()).isEqualTo(300);
        assertThat(all.latencyRequests()).as("cache hits are left out of latency").isEqualTo(6);
        assertThat(all.latencySumMs()).isEqualTo(9630);
        // 100 and 60 ms -> (50,100]; 300 -> (250,500]; 9000 -> (5000,10000]; 50 -> (25,50]; 120 -> (100,250]
        assertThat(all.latencyBuckets()).containsExactly(0, 0, 1, 2, 1, 1, 0, 0, 0, 1, 0, 0, 0);
    }

    @Test
    void groupsByHourModelProviderAndKey() {
        repository.refreshRollups(FROM, TO);

        assertThat(counts(Dimension.HOUR)).containsOnly(
                Map.entry("2026-12-01T10:00:00Z", 4L), Map.entry("2026-12-01T11:00:00Z", 3L));
        assertThat(counts(Dimension.DAY)).containsOnly(Map.entry("2026-12-01T00:00:00Z", 7L));
        assertThat(counts(Dimension.MODEL)).containsOnly(Map.entry("m1", 4L), Map.entry("m2", 3L));
        assertThat(counts(Dimension.PROVIDER)).containsOnly(Map.entry("gemini", 4L), Map.entry("groq", 3L));
        assertThat(counts(Dimension.KEY)).containsOnly(
                Map.entry(keyA.toString(), 5L), Map.entry(keyB.toString(), 2L));
    }

    private Map<String, Long> counts(Dimension dimension) {
        return repository.aggregate(dimension, FROM, TO, Filter.NONE).stream()
                .collect(Collectors.toMap(Aggregate::group, Aggregate::requests));
    }

    @Test
    void filtersByModelProviderAndKey() {
        repository.refreshRollups(FROM, TO);

        assertThat(total(new Filter("m2", null, null)).requests()).isEqualTo(3);
        assertThat(total(new Filter(null, "gemini", null)).requests()).isEqualTo(4);
        assertThat(total(new Filter(null, null, keyB)).requests()).isEqualTo(2);
        assertThat(total(new Filter("m2", "groq", keyA)).requests()).isEqualTo(1);
        assertThat(repository.aggregate(Dimension.HOUR, FROM, TO, new Filter("nope", null, null))).isEmpty();
    }

    @Test
    void anEmptyRangeStillYieldsOneZeroRowForTheTotal() {
        var none = repository.aggregate(Dimension.ALL, FROM.minusSeconds(86_400), FROM.minusSeconds(3600),
                Filter.NONE);

        assertThat(none).singleElement().satisfies(row -> assertThat(row.requests()).isZero());
    }

    @Test
    void refreshingAgainReplacesRatherThanDoubles() {
        repository.refreshRollups(FROM, TO);
        log(keyB, "m2", "m2", "groq", "2026-12-01T11:40:00Z", 200, 10, 1, 1, 2, false, false, 1L, 0L, null);
        repository.refreshRollups(FROM, TO);

        assertThat(total(Filter.NONE).requests()).isEqualTo(8);
    }

    @Test
    void resumesFromTheNewestRollupOrTheOldestLog() {
        assertThat(repository.rollupResumePoint()).isEqualTo(FROM.plusSeconds(5 * 60));

        repository.refreshRollups(FROM, TO);

        assertThat(repository.rollupResumePoint()).isEqualTo(Instant.parse("2026-12-01T11:00:00Z"));
    }

    @Test
    void aggregatesPerPromptFromTheRawLogs() {
        var prompts = repository.aggregateByPrompt(FROM, TO);

        assertThat(prompts).singleElement().satisfies(row -> {
            assertThat(row.group()).isEqualTo("bot");
            assertThat(row.requests()).isEqualTo(1);
            assertThat(row.notionalCostMicros()).isEqualTo(5);
            assertThat(row.latencySumMs()).isEqualTo(120);
        });
    }

    @Test
    void namesTheOwnersOfKeys() {
        assertThat(repository.keyOwners(List.of(keyA.toString(), keyB.toString(), "unknown")))
                .containsOnly(Map.entry(keyA.toString(), "alice"), Map.entry(keyB.toString(), "bob"));
        assertThat(repository.keyOwners(List.of())).isEmpty();
    }

    private List<RequestRecord> requests(Integer status, boolean errorsOnly, Boolean cacheHit, Boolean fallback,
                                         String prompt, UUID key, int limit, long offset) {
        return repository.findRequests(new RequestFilter(FROM, TO, null, null, key, status, errorsOnly, cacheHit,
                fallback, prompt), limit, offset);
    }

    @Test
    void listsRequestsNewestFirstWithTheirKeyOwner() {
        var rows = requests(null, false, null, null, null, null, 50, 0);

        assertThat(rows).hasSize(7);
        assertThat(rows.getFirst().createdAt()).isEqualTo(Instant.parse("2026-12-01T11:25:00Z"));
        assertThat(rows.getFirst().keyOwner()).isEqualTo("bob");
        assertThat(rows).extracting(RequestRecord::createdAt).isSortedAccordingTo(java.util.Comparator.reverseOrder());
    }

    @Test
    void filtersTheRequestList() {
        assertThat(requests(502, false, null, null, null, null, 50, 0)).hasSize(1);
        assertThat(requests(null, true, null, null, null, null, 50, 0))
                .extracting(RequestRecord::status).containsExactly(502);
        assertThat(requests(null, false, true, null, null, null, 50, 0))
                .singleElement().satisfies(row -> assertThat(row.savedCostMicros()).isEqualTo(300));
        assertThat(requests(null, false, null, true, null, null, 50, 0))
                .singleElement().satisfies(row -> {
                    assertThat(row.requestedModel()).isEqualTo("m1");
                    assertThat(row.model()).isEqualTo("m2");
                });
        assertThat(requests(null, false, null, null, "bot", null, 50, 0)).hasSize(1);
        assertThat(requests(null, false, null, null, null, keyB, 50, 0)).hasSize(2);
    }

    @Test
    void fetchesOneExtraRowSoThePageCanTellWhetherMoreFollow() {
        assertThat(requests(null, false, null, null, null, null, 3, 0)).hasSize(4);
        assertThat(requests(null, false, null, null, null, null, 3, 6)).hasSize(1);
        assertThat(requests(null, false, null, null, null, null, 3, 7)).isEmpty();
    }
}
