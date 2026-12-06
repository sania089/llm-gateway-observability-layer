package com.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Runs against real Postgres (Flyway migrations included); skipped automatically when Docker is unavailable. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(RouteOverrideRepository.class)
class RouteOverrideRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private RouteOverrideRepository repository;

    @Test
    void storesReplacesAndDeletesAnOverrideKeepingItsOrder() {
        assertThat(repository.findFallbacks("gemini-a")).isEmpty();

        repository.save("gemini-a", List.of("openai/gpt-oss-120b", "gemini-b"));
        assertThat(repository.findFallbacks("gemini-a")).contains(List.of("openai/gpt-oss-120b", "gemini-b"));

        repository.save("gemini-a", List.of());
        assertThat(repository.findFallbacks("gemini-a")).contains(List.of());

        assertThat(repository.delete("gemini-a")).isTrue();
        assertThat(repository.delete("gemini-a")).isFalse();
        assertThat(repository.findFallbacks("gemini-a")).isEmpty();
    }

    @Test
    void findsEveryOverrideByModel() {
        repository.save("gemini-x", List.of("openai/gpt-oss-120b"));
        repository.save("gemini-y", List.of());

        assertThat(repository.findAll()).containsEntry("gemini-x", List.of("openai/gpt-oss-120b"))
                .containsEntry("gemini-y", List.of());
    }
}
