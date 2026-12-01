package com.gateway.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ApiKeyRepository {

    private static final String LIMIT_COLUMNS = """
            requests_per_minute, tokens_per_minute, daily_budget_micros, monthly_budget_micros,
            daily_token_budget, monthly_token_budget, provider_share_percent""";
    private static final String INSERT = """
            INSERT INTO api_keys (id, key_hash, key_prefix, owner, cache_ttl_seconds, created_at, %s)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".formatted(LIMIT_COLUMNS);
    private static final String FIND_ACTIVE_BY_HASH = """
            SELECT id, owner, cache_ttl_seconds, %s
            FROM api_keys WHERE key_hash = ? AND status = 'active'""".formatted(LIMIT_COLUMNS);
    private static final String FIND_LIMITS = "SELECT %s FROM api_keys WHERE id = ?".formatted(LIMIT_COLUMNS);
    private static final String UPDATE_LIMITS = """
            UPDATE api_keys SET (%s) = (?, ?, ?, ?, ?, ?, ?) WHERE id = ?""".formatted(LIMIT_COLUMNS);

    private final JdbcTemplate jdbcTemplate;

    ApiKeyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** A new key's row: everything but the limits identifies it. */
    record NewApiKey(UUID id, String keyHash, String keyPrefix, String owner, Integer cacheTtlSeconds,
                     ApiKeyLimits limits, Instant createdAt) {
    }

    void insert(NewApiKey key) {
        var limits = key.limits();
        jdbcTemplate.update(INSERT, key.id(), key.keyHash(), key.keyPrefix(), key.owner(), key.cacheTtlSeconds(),
                OffsetDateTime.ofInstant(key.createdAt(), ZoneOffset.UTC),
                limits.requestsPerMinute(), limits.tokensPerMinute(), limits.dailyBudgetMicros(),
                limits.monthlyBudgetMicros(), limits.dailyTokenBudget(), limits.monthlyTokenBudget(),
                limits.providerSharePercent());
    }

    Optional<ApiKeyPrincipal> findActiveByHash(String keyHash) {
        return jdbcTemplate.query(FIND_ACTIVE_BY_HASH,
                        (rs, rowNum) -> new ApiKeyPrincipal(rs.getObject("id", UUID.class), rs.getString("owner"),
                                rs.getObject("cache_ttl_seconds", Integer.class), limits(rs)),
                        keyHash)
                .stream().findFirst();
    }

    Optional<ApiKeyLimits> findLimits(UUID id) {
        return jdbcTemplate.query(FIND_LIMITS, (rs, rowNum) -> limits(rs), id).stream().findFirst();
    }

    /** Replaces every limit. False when there is no such key. */
    boolean updateLimits(UUID id, ApiKeyLimits limits) {
        return jdbcTemplate.update(UPDATE_LIMITS, limits.requestsPerMinute(), limits.tokensPerMinute(),
                limits.dailyBudgetMicros(), limits.monthlyBudgetMicros(), limits.dailyTokenBudget(),
                limits.monthlyTokenBudget(), limits.providerSharePercent(), id) == 1;
    }

    private static ApiKeyLimits limits(ResultSet rs) throws SQLException {
        return new ApiKeyLimits(
                rs.getObject("requests_per_minute", Integer.class),
                rs.getObject("tokens_per_minute", Integer.class),
                rs.getObject("daily_budget_micros", Long.class),
                rs.getObject("monthly_budget_micros", Long.class),
                rs.getObject("daily_token_budget", Long.class),
                rs.getObject("monthly_token_budget", Long.class),
                rs.getObject("provider_share_percent", Integer.class));
    }
}
