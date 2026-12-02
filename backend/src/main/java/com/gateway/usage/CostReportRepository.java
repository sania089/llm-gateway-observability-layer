package com.gateway.usage;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cost aggregations over {@code request_logs}. */
@Repository
public class CostReportRepository {

    private static final String DAILY_COSTS = """
            SELECT (created_at AT TIME ZONE 'UTC')::date AS day,
                   api_key_id,
                   model,
                   count(*)                              AS requests,
                   coalesce(sum(total_tokens) FILTER (WHERE NOT cache_hit), 0) AS total_tokens,
                   coalesce(sum(notional_cost_micros), 0) AS notional_cost_micros,
                   count(*) FILTER (WHERE notional_cost_micros IS NULL
                                       OR saved_cost_micros IS NULL)           AS unpriced_requests,
                   count(*) FILTER (WHERE cache_hit)                           AS cache_hits,
                   coalesce(sum(total_tokens) FILTER (WHERE cache_hit), 0)     AS saved_tokens,
                   coalesce(sum(saved_cost_micros), 0)                         AS saved_cost_micros
            FROM request_logs
            WHERE created_at >= ? AND created_at < ?
            GROUP BY day, api_key_id, model
            ORDER BY day, api_key_id, model""";

    private static final String KEY_SPEND = """
            SELECT coalesce(sum(notional_cost_micros), 0)                      AS notional_cost_micros,
                   coalesce(sum(total_tokens) FILTER (WHERE NOT cache_hit), 0) AS total_tokens
            FROM request_logs
            WHERE api_key_id = ? AND created_at >= ?""";

    private final JdbcTemplate jdbcTemplate;

    CostReportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Cost by day, API key and model for requests in {@code [from, to)}. */
    public List<DailyCost> findDailyCosts(Instant from, Instant to) {
        return jdbcTemplate.query(DAILY_COSTS,
                (rs, rowNum) -> new DailyCost(
                        rs.getObject("day", LocalDate.class),
                        rs.getObject("api_key_id", UUID.class),
                        rs.getString("model"),
                        rs.getLong("requests"),
                        rs.getLong("total_tokens"),
                        rs.getLong("notional_cost_micros"),
                        rs.getLong("unpriced_requests"),
                        rs.getLong("cache_hits"),
                        rs.getLong("saved_tokens"),
                        rs.getLong("saved_cost_micros")),
                OffsetDateTime.ofInstant(from, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(to, ZoneOffset.UTC));
    }

    /** What one key has consumed since {@code from}. */
    public KeySpend findSpend(UUID apiKeyId, Instant from) {
        return jdbcTemplate.queryForObject(KEY_SPEND,
                (rs, rowNum) -> new KeySpend(rs.getLong("notional_cost_micros"), rs.getLong("total_tokens")),
                apiKeyId, OffsetDateTime.ofInstant(from, ZoneOffset.UTC));
    }
}
