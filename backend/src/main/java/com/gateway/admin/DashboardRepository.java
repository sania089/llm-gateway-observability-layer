package com.gateway.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Dashboard reads. Traffic aggregates come from {@code request_rollups_hourly} (fast, hour granularity, up to one
 * rollup interval behind); individual requests and per-prompt figures come from {@code request_logs}.
 */
@Repository
class DashboardRepository {

    enum Dimension {
        ALL("'all'"),
        HOUR("to_char(hour AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:00:00\"Z\"')"),
        DAY("to_char(hour AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"00:00:00\"Z\"')"),
        MODEL("model"),
        KEY("api_key_id::text"),
        PROVIDER("provider");

        private final String expression;

        Dimension(String expression) {
            this.expression = expression;
        }
    }

    /** Null fields do not filter. */
    record Filter(String model, String provider, UUID apiKeyId) {
        static final Filter NONE = new Filter(null, null, null);
    }

    record RequestFilter(Instant from, Instant to, String model, String provider, UUID apiKeyId, Integer status,
                         boolean errorsOnly, Boolean cacheHit, Boolean fallbackUsed, String prompt) {
    }

    /** A rollup column and the expression over {@code request_logs} that produces it. */
    private record Metric(String column, String expression) {
    }

    /** The one definition of every figure, shared by the rollup job and the per-prompt query. */
    private static final List<Metric> METRICS = Stream.concat(
            Stream.of(
                    new Metric("requests", "count(*)"),
                    new Metric("errors", "count(*) FILTER (WHERE status >= 400 AND status <> 499)"),
                    new Metric("cache_hits", "count(*) FILTER (WHERE cache_hit)"),
                    new Metric("fallbacks", "count(*) FILTER (WHERE fallback_used)"),
                    new Metric("prompt_tokens",
                            "coalesce(sum(prompt_tokens) FILTER (WHERE NOT cache_hit), 0)::bigint"),
                    new Metric("completion_tokens",
                            "coalesce(sum(completion_tokens) FILTER (WHERE NOT cache_hit), 0)::bigint"),
                    new Metric("total_tokens",
                            "coalesce(sum(total_tokens) FILTER (WHERE NOT cache_hit), 0)::bigint"),
                    new Metric("notional_cost_micros", "coalesce(sum(notional_cost_micros), 0)::bigint"),
                    new Metric("saved_tokens",
                            "coalesce(sum(total_tokens) FILTER (WHERE cache_hit), 0)::bigint"),
                    new Metric("saved_cost_micros", "coalesce(sum(saved_cost_micros), 0)::bigint"),
                    new Metric("latency_requests", "count(*) FILTER (WHERE NOT cache_hit)"),
                    new Metric("latency_sum_ms",
                            "coalesce(sum(latency_ms) FILTER (WHERE NOT cache_hit), 0)::bigint")),
            IntStream.range(0, LatencyHistogram.BUCKETS).mapToObj(bucket -> new Metric(
                    LatencyHistogram.column(bucket),
                    "count(*) FILTER (WHERE NOT cache_hit AND %s)"
                            .formatted(LatencyHistogram.predicate(bucket, "latency_ms")))))
            .toList();

    private static final String METRIC_COLUMNS = String.join(", ", METRICS.stream().map(Metric::column).toList());

    private static final String LOG_METRICS = String.join(", ",
            METRICS.stream().map(metric -> metric.expression() + " AS " + metric.column()).toList());

    private static final String ROLLUP_SUMS = String.join(", ",
            METRICS.stream().map(metric -> "coalesce(sum(%1$s), 0)::bigint AS %1$s".formatted(metric.column()))
                    .toList());

    private static final String ROLLUP_UPDATE = String.join(", ",
            METRICS.stream().map(metric -> "%1$s = EXCLUDED.%1$s".formatted(metric.column())).toList());

    private static final String UPSERT_ROLLUPS = """
            INSERT INTO request_rollups_hourly (hour, api_key_id, model, provider, %s)
            SELECT date_trunc('hour', created_at AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' AS hour,
                   api_key_id, model, coalesce(provider, '') AS provider, %s
            FROM request_logs
            WHERE created_at >= ? AND created_at < ?
            GROUP BY 1, 2, 3, 4
            ON CONFLICT (hour, api_key_id, model, provider) DO UPDATE SET %s"""
            .formatted(METRIC_COLUMNS, LOG_METRICS, ROLLUP_UPDATE);

    private static final String PROMPT_BREAKDOWN = """
            SELECT prompt_name AS grp, %s
            FROM request_logs
            WHERE prompt_name IS NOT NULL AND created_at >= ? AND created_at < ?
            GROUP BY prompt_name
            ORDER BY prompt_name""".formatted(LOG_METRICS);

    private static final String REQUEST_COLUMNS = """
            SELECT l.id, l.created_at, l.api_key_id, k.owner, k.key_prefix, l.requested_model, l.model, l.provider,
                   l.status, l.latency_ms, l.prompt_tokens, l.completion_tokens, l.total_tokens,
                   l.tokens_estimated, l.cache_hit, l.fallback_used, l.error_code, l.prompt_name,
                   l.prompt_version, l.notional_cost_micros, l.saved_cost_micros
            FROM request_logs l JOIN api_keys k ON k.id = l.api_key_id
            WHERE l.created_at >= ? AND l.created_at < ?""";

    private final JdbcTemplate jdbcTemplate;

    DashboardRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Recomputes the rollups for every hour touching {@code [from, to)}; safe to repeat. Returns rows written. */
    int refreshRollups(Instant from, Instant to) {
        return jdbcTemplate.update(UPSERT_ROLLUPS, utc(from.truncatedTo(ChronoUnit.HOURS)), utc(to));
    }

    /** Where the next rollup run should start: the latest rolled-up hour, or the oldest log; null if no logs. */
    Instant rollupResumePoint() {
        var latest = jdbcTemplate.queryForObject(
                "SELECT max(hour) FROM request_rollups_hourly", OffsetDateTime.class);
        if (latest == null) {
            latest = jdbcTemplate.queryForObject("SELECT min(created_at) FROM request_logs", OffsetDateTime.class);
        }
        return latest == null ? null : latest.toInstant();
    }

    /** Totals per group over the hours in {@code [from, to)}, ordered by group. */
    List<Aggregate> aggregate(Dimension dimension, Instant from, Instant to, Filter filter) {
        var sql = new StringBuilder("SELECT %s AS grp, %s FROM request_rollups_hourly WHERE hour >= ? AND hour < ?"
                .formatted(dimension.expression, ROLLUP_SUMS));
        var args = new ArrayList<Object>(List.of(utc(from.truncatedTo(ChronoUnit.HOURS)), utc(to)));
        if (filter.model() != null) {
            sql.append(" AND model = ?");
            args.add(filter.model());
        }
        if (filter.provider() != null) {
            sql.append(" AND provider = ?");
            args.add(filter.provider());
        }
        if (filter.apiKeyId() != null) {
            sql.append(" AND api_key_id = ?");
            args.add(filter.apiKeyId());
        }
        if (dimension != Dimension.ALL) {
            sql.append(" GROUP BY grp ORDER BY grp");
        }
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> aggregate(rs), args.toArray());
    }

    /** Totals per prompt name, from the raw logs (the rollups are not split by prompt). */
    List<Aggregate> aggregateByPrompt(Instant from, Instant to) {
        return jdbcTemplate.query(PROMPT_BREAKDOWN, (rs, rowNum) -> aggregate(rs), utc(from), utc(to));
    }

    /** Owner labels for the given API key ids. */
    Map<String, String> keyOwners(List<String> keyIds) {
        if (keyIds.isEmpty()) {
            return Map.of();
        }
        var placeholders = String.join(", ", keyIds.stream().map(id -> "?").toList());
        var owners = new HashMap<String, String>();
        jdbcTemplate.query("SELECT id::text AS id, owner FROM api_keys WHERE id::text IN (%s)"
                .formatted(placeholders), rs -> {
            owners.put(rs.getString("id"), rs.getString("owner"));
        }, keyIds.toArray());
        return owners;
    }

    /** One page of requests, newest first. Fetches one extra row so the caller can tell whether more follow. */
    List<RequestRecord> findRequests(RequestFilter filter, int limit, long offset) {
        var sql = new StringBuilder(REQUEST_COLUMNS);
        var args = new ArrayList<Object>(List.of(utc(filter.from()), utc(filter.to())));
        if (filter.model() != null) {
            sql.append(" AND l.model = ?");
            args.add(filter.model());
        }
        if (filter.provider() != null) {
            sql.append(" AND l.provider = ?");
            args.add(filter.provider());
        }
        if (filter.apiKeyId() != null) {
            sql.append(" AND l.api_key_id = ?");
            args.add(filter.apiKeyId());
        }
        if (filter.status() != null) {
            sql.append(" AND l.status = ?");
            args.add(filter.status());
        }
        if (filter.errorsOnly()) {
            sql.append(" AND l.status >= 400 AND l.status <> 499");
        }
        if (filter.cacheHit() != null) {
            sql.append(" AND l.cache_hit = ?");
            args.add(filter.cacheHit());
        }
        if (filter.fallbackUsed() != null) {
            sql.append(" AND l.fallback_used = ?");
            args.add(filter.fallbackUsed());
        }
        if (filter.prompt() != null) {
            sql.append(" AND l.prompt_name = ?");
            args.add(filter.prompt());
        }
        sql.append(" ORDER BY l.created_at DESC, l.id DESC LIMIT ? OFFSET ?");
        args.add(limit + 1);
        args.add(offset);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> request(rs), args.toArray());
    }

    private static Aggregate aggregate(ResultSet rs) throws SQLException {
        long[] buckets = new long[LatencyHistogram.BUCKETS];
        for (int bucket = 0; bucket < buckets.length; bucket++) {
            buckets[bucket] = rs.getLong(LatencyHistogram.column(bucket));
        }
        return new Aggregate(rs.getString("grp"), rs.getLong("requests"), rs.getLong("errors"),
                rs.getLong("cache_hits"), rs.getLong("fallbacks"), rs.getLong("prompt_tokens"),
                rs.getLong("completion_tokens"), rs.getLong("total_tokens"), rs.getLong("notional_cost_micros"),
                rs.getLong("saved_tokens"), rs.getLong("saved_cost_micros"), rs.getLong("latency_requests"),
                rs.getLong("latency_sum_ms"), buckets);
    }

    private static RequestRecord request(ResultSet rs) throws SQLException {
        return new RequestRecord(
                rs.getLong("id"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("api_key_id", UUID.class),
                rs.getString("owner"),
                rs.getString("key_prefix"),
                rs.getString("requested_model"),
                rs.getString("model"),
                rs.getString("provider"),
                rs.getInt("status"),
                rs.getInt("latency_ms"),
                rs.getObject("prompt_tokens", Integer.class),
                rs.getObject("completion_tokens", Integer.class),
                rs.getObject("total_tokens", Integer.class),
                rs.getBoolean("tokens_estimated"),
                rs.getBoolean("cache_hit"),
                rs.getBoolean("fallback_used"),
                rs.getString("error_code"),
                rs.getString("prompt_name"),
                rs.getObject("prompt_version", Integer.class),
                rs.getObject("notional_cost_micros", Long.class),
                rs.getObject("saved_cost_micros", Long.class));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
