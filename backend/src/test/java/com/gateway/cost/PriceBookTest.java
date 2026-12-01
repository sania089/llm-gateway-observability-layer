package com.gateway.cost;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PriceBookTest {

    private static final Instant OLD = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant NEW = Instant.parse("2027-01-01T00:00:00Z");

    private final PriceBook book = new PriceBook(List.of(
            new ModelPrice("gemini", "flash", 2_000_000, 0, NEW),
            new ModelPrice("gemini", "flash", 1_000_000, 0, OLD)));

    @Test
    void usesThePriceInForceWhenTheRequestWasMade() {
        assertThat(book.costMicros("gemini", "flash", NEW.minusSeconds(1), 10, 0)).hasValue(10);
        assertThat(book.costMicros("gemini", "flash", NEW, 10, 0)).hasValue(20);
    }

    @Test
    void hasNoCostBeforeTheFirstPriceTakesEffect() {
        assertThat(book.costMicros("gemini", "flash", OLD.minusSeconds(1), 10, 0)).isEmpty();
    }

    @Test
    void matchesBothProviderAndModel() {
        assertThat(book.costMicros("groq", "flash", NEW, 10, 0)).isEmpty();
        assertThat(book.costMicros("gemini", "pro", NEW, 10, 0)).isEmpty();
    }
}
