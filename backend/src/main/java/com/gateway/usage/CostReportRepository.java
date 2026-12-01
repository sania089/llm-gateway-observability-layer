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
                   coalesce(sum(total_tokens), 0)        AS total_tokens,
                   coalesce(sum(notional_cost_micros), 0) AS notional_cost_micros,
                   count(*) FILTER (WHERE notional_cost_micros IS NULL) AS unpriced_requests
            FROM request_logs
            WHERE created_at >= ? AND created_at < ?
            GROUP BY day, api_key_id, model
            ORDER BY day, api_key_id, model""";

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
                        rs.getLong("unpriced_requests")),
                OffsetDateTime.ofInstant(from, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(to, ZoneOffset.UTC));
    }
}
