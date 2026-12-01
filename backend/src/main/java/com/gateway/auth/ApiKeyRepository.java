package com.gateway.auth;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ApiKeyRepository {

    private static final String INSERT = """
            INSERT INTO api_keys (id, key_hash, key_prefix, owner, cache_ttl_seconds, created_at)
            VALUES (?, ?, ?, ?, ?, ?)""";
    private static final String FIND_ACTIVE_BY_HASH = """
            SELECT id, owner, cache_ttl_seconds FROM api_keys WHERE key_hash = ? AND status = 'active'""";

    private final JdbcTemplate jdbcTemplate;

    ApiKeyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void insert(UUID id, String keyHash, String keyPrefix, String owner, Integer cacheTtlSeconds,
                Instant createdAt) {
        jdbcTemplate.update(INSERT, id, keyHash, keyPrefix, owner, cacheTtlSeconds,
                OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC));
    }

    Optional<ApiKeyPrincipal> findActiveByHash(String keyHash) {
        return jdbcTemplate.query(FIND_ACTIVE_BY_HASH,
                        (rs, rowNum) -> new ApiKeyPrincipal(rs.getObject("id", UUID.class), rs.getString("owner"),
                                rs.getObject("cache_ttl_seconds", Integer.class)),
                        keyHash)
                .stream().findFirst();
    }
}
