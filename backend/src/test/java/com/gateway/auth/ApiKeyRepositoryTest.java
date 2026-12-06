package com.gateway.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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

/** Runs against real Postgres (Flyway migrations included); skipped automatically when Docker is unavailable. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(ApiKeyRepository.class)
class ApiKeyRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private ApiKeyRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final ApiKeyLimits ALL_LIMITS =
            new ApiKeyLimits(10, 2_000, 3_000L, 4_000L, 5_000L, 6_000L, 25);

    private UUID insert(String hash, Integer cacheTtlSeconds, ApiKeyLimits limits) {
        var id = UUID.randomUUID();
        repository.insert(new ApiKeyRepository.NewApiKey(
                id, hash, "gw-abcde", "billing", cacheTtlSeconds, true, limits, Instant.now()));
        return id;
    }

    @Test
    void findsAnActiveKeyByItsHash() {
        var id = insert("hash-active", null, ApiKeyLimits.NONE);

        assertThat(repository.findActiveByHash("hash-active"))
                .contains(new ApiKeyPrincipal(id, "billing", null, ApiKeyLimits.NONE));
    }

    @Test
    void returnsTheKeysOwnCacheTtl() {
        var id = insert("hash-ttl", 90, ApiKeyLimits.NONE);

        assertThat(repository.findActiveByHash("hash-ttl"))
                .contains(new ApiKeyPrincipal(id, "billing", 90, ApiKeyLimits.NONE));
    }

    @Test
    void storesEveryLimitAndReturnsItWithTheKey() {
        var id = insert("hash-limits", null, ALL_LIMITS);

        assertThat(repository.findActiveByHash("hash-limits"))
                .contains(new ApiKeyPrincipal(id, "billing", null, ALL_LIMITS));
        assertThat(repository.findLimits(id)).contains(ALL_LIMITS);
    }

    @Test
    void replacesAllLimitsOfAKey() {
        var id = insert("hash-update", null, ALL_LIMITS);
        var onlyRate = new ApiKeyLimits(5, null, null, null, null, null, null);

        assertThat(repository.updateLimits(id, onlyRate)).isTrue();

        assertThat(repository.findLimits(id)).contains(onlyRate);
    }

    @Test
    void findsAndUpdatesNothingForAnUnknownId() {
        assertThat(repository.findLimits(UUID.randomUUID())).isEmpty();
        assertThat(repository.updateLimits(UUID.randomUUID(), ALL_LIMITS)).isFalse();
    }

    @Test
    void doesNotFindUnknownOrRevokedKeys() {
        insert("hash-revoked", null, ApiKeyLimits.NONE);
        jdbcTemplate.update("UPDATE api_keys SET status = 'revoked' WHERE key_hash = 'hash-revoked'");

        assertThat(repository.findActiveByHash("hash-revoked")).isEmpty();
        assertThat(repository.findActiveByHash("hash-unknown")).isEmpty();
    }

    @Test
    void listsKeysNewestFirstWithoutExposingTheHash() {
        var older = insert("hash-older", null, ApiKeyLimits.NONE);
        var newer = insert("hash-newer", 30, ALL_LIMITS);
        jdbcTemplate.update("UPDATE api_keys SET created_at = now() - interval '1 day' WHERE id = ?", older);

        var keys = repository.list(10, 0);

        assertThat(keys).extracting(ApiKeyInfo::id).containsExactly(newer, older);
        assertThat(keys.getFirst().limits()).isEqualTo(ALL_LIMITS);
        assertThat(keys.getFirst().status()).isEqualTo("active");
        assertThat(repository.list(1, 1)).extracting(ApiKeyInfo::id).containsExactly(older);
    }

    @Test
    void revokedKeysStopAuthenticating() {
        var id = insert("hash-to-revoke", null, ApiKeyLimits.NONE);

        assertThat(repository.revoke(id)).isTrue();
        assertThat(repository.revoke(id)).isTrue();

        assertThat(repository.findActiveByHash("hash-to-revoke")).isEmpty();
        assertThat(repository.revoke(UUID.randomUUID())).isFalse();
    }

    @Test
    void updatesCacheTtlAndPayloadStorage() {
        var id = insert("hash-settings", null, ApiKeyLimits.NONE);

        assertThat(repository.updateSettings(id, 0, false)).isTrue();

        assertThat(repository.findActiveByHash("hash-settings"))
                .contains(new ApiKeyPrincipal(id, "billing", 0, false, ApiKeyLimits.NONE));
        assertThat(repository.updateSettings(UUID.randomUUID(), 0, false)).isFalse();
    }
}
