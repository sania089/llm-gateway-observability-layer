package com.gateway.usage;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Per-version aggregations over {@code request_logs}, for comparing the versions of a prompt. */
@Repository
public class PromptStatsRepository {

    private static final String BY_VERSION = """
            SELECT prompt_version,
                   count(*)                                                AS requests,
                   count(*) FILTER (WHERE status >= 400 AND status <> 499) AS errors,
                   count(*) FILTER (WHERE cache_hit)                       AS cache_hits,
                   (avg(latency_ms) FILTER (WHERE status = 200 AND NOT cache_hit))::float8           AS avg_latency,
                   (avg(notional_cost_micros) FILTER (WHERE status = 200 AND NOT cache_hit))::float8 AS avg_cost,
                   (avg(total_tokens) FILTER (WHERE status = 200 AND NOT cache_hit))::float8         AS avg_tokens
            FROM request_logs
            WHERE prompt_name = ? AND created_at >= ? AND created_at < ?
            GROUP BY prompt_version
            ORDER BY prompt_version""";

    private final JdbcTemplate jdbcTemplate;

    PromptStatsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** The versions of the prompt that had requests in {@code [from, to)}. */
    public List<PromptVersionStats> findByVersion(String promptName, Instant from, Instant to) {
        return jdbcTemplate.query(BY_VERSION,
                (rs, rowNum) -> {
                    long requests = rs.getLong("requests");
                    long errors = rs.getLong("errors");
                    return new PromptVersionStats(rs.getInt("prompt_version"), requests, errors,
                            (double) errors / requests, rs.getLong("cache_hits"),
                            rs.getObject("avg_latency", Double.class),
                            rs.getObject("avg_cost", Double.class),
                            rs.getObject("avg_tokens", Double.class));
                },
                promptName,
                OffsetDateTime.ofInstant(from, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(to, ZoneOffset.UTC));
    }
}
