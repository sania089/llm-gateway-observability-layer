package com.gateway.cost;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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
@Import(ModelPricingRepository.class)
class ModelPricingRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private ModelPricingRepository repository;

    @Test
    void addsALaterPriceWithoutTouchingTheEarlierOne() {
        var from = Instant.parse("2030-01-01T00:00:00Z");

        repository.save("gemini", "gemini-3.5-flash-lite", 400_000, 3_000_000, from);

        var rows = repository.list(500, 0).stream()
                .filter(row -> row.model().equals("gemini-3.5-flash-lite")).toList();
        assertThat(rows).extracting(PricingEntry::inputMicrosPerMillion).containsExactly(400_000L, 300_000L);
        assertThat(rows.getFirst().freeTier()).isTrue();
    }

    @Test
    void replacesThePriceOfTheSameEffectiveInstant() {
        var from = Instant.parse("2031-01-01T00:00:00Z");
        repository.save("groq", "openai/gpt-oss-20b", 1, 2, from);

        repository.save("groq", "openai/gpt-oss-20b", 3, 4, from);

        assertThat(repository.list(500, 0)).filteredOn(row -> row.effectiveFrom().equals(from))
                .singleElement().satisfies(row -> assertThat(row.outputMicrosPerMillion()).isEqualTo(4));
    }

    @Test
    void marksAModelSeenForTheFirstTimeAsFreeTier() {
        repository.save("groq", "brand-new-model", 1, 1, Instant.parse("2026-06-01T00:00:00Z"));

        assertThat(repository.list(500, 0)).filteredOn(row -> row.model().equals("brand-new-model"))
                .singleElement().satisfies(row -> assertThat(row.freeTier()).isTrue());
    }

    @Test
    void loadsTheNewPriceIntoThePriceBook() {
        repository.save("gemini", "gemini-priced", 10, 20, Instant.parse("2026-01-01T00:00:00Z"));

        assertThat(repository.loadPriceBook().prices()).anyMatch(price -> price.model().equals("gemini-priced"));
    }
}
