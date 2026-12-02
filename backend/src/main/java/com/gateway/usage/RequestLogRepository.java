package com.gateway.usage;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class RequestLogRepository {

    private static final String INSERT = """
            INSERT INTO request_logs (created_at, api_key_id, model, provider, latency_ms, status,
                                      prompt_tokens, completion_tokens, total_tokens, tokens_estimated,
                                      error_code, notional_cost_micros, cache_hit, saved_cost_micros,
                                      requested_model, fallback_used, prompt_name, prompt_version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    private final JdbcTemplate jdbcTemplate;

    RequestLogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void insertAll(List<PricedRequestLog> rows) {
        jdbcTemplate.batchUpdate(INSERT, rows, rows.size(), (statement, row) -> {
            var log = row.log();
            statement.setObject(1, OffsetDateTime.ofInstant(log.createdAt(), ZoneOffset.UTC));
            statement.setObject(2, log.apiKeyId());
            statement.setString(3, log.model());
            statement.setString(4, log.provider());
            statement.setInt(5, log.latencyMs());
            statement.setInt(6, log.status());
            statement.setObject(7, log.promptTokens(), Types.INTEGER);
            statement.setObject(8, log.completionTokens(), Types.INTEGER);
            statement.setObject(9, log.totalTokens(), Types.INTEGER);
            statement.setBoolean(10, log.tokensEstimated());
            statement.setString(11, log.errorCode());
            statement.setObject(12, row.notionalCostMicros(), Types.BIGINT);
            statement.setBoolean(13, log.cacheHit());
            statement.setObject(14, row.savedCostMicros(), Types.BIGINT);
            statement.setString(15, log.requestedModel());
            statement.setBoolean(16, log.fallbackUsed());
            statement.setString(17, log.promptName());
            statement.setObject(18, log.promptVersion(), Types.INTEGER);
        });
    }
}
