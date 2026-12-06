package com.gateway.cost;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ModelPricingRepository {

    private static final String FIND_ALL = """
            SELECT provider, model, input_micros_per_million, output_micros_per_million, effective_from
            FROM model_pricing""";

    private static final String LIST = """
            SELECT provider, model, input_micros_per_million, output_micros_per_million, effective_from, free_tier
            FROM model_pricing ORDER BY provider, model, effective_from DESC LIMIT ? OFFSET ?""";
    // A new price keeps the free-tier flag of the model's latest row; a model seen for the first time is free tier.
    private static final String UPSERT = """
            INSERT INTO model_pricing
                (provider, model, input_micros_per_million, output_micros_per_million, effective_from, free_tier)
            VALUES (?, ?, ?, ?, ?, COALESCE(
                (SELECT free_tier FROM model_pricing WHERE provider = ? AND model = ?
                 ORDER BY effective_from DESC LIMIT 1), true))
            ON CONFLICT (provider, model, effective_from) DO UPDATE SET
                input_micros_per_million = excluded.input_micros_per_million,
                output_micros_per_million = excluded.output_micros_per_million""";

    private final JdbcTemplate jdbcTemplate;

    ModelPricingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** The table holds a few rows per model, so it is read whole; edits apply from the next call. */
    public PriceBook loadPriceBook() {
        return new PriceBook(jdbcTemplate.query(FIND_ALL, (rs, rowNum) -> new ModelPrice(
                rs.getString("provider"),
                rs.getString("model"),
                rs.getLong("input_micros_per_million"),
                rs.getLong("output_micros_per_million"),
                rs.getObject("effective_from", OffsetDateTime.class).toInstant())));
    }

    public List<PricingEntry> list(int limit, int offset) {
        return jdbcTemplate.query(LIST, (rs, rowNum) -> new PricingEntry(
                rs.getString("provider"),
                rs.getString("model"),
                rs.getLong("input_micros_per_million"),
                rs.getLong("output_micros_per_million"),
                rs.getObject("effective_from", OffsetDateTime.class).toInstant(),
                rs.getBoolean("free_tier")), limit, offset);
    }

    /** Past requests keep the price in force when they ran, so a change applies only from {@code effectiveFrom}. */
    public void save(String provider, String model, long inputMicrosPerMillion, long outputMicrosPerMillion,
                     Instant effectiveFrom) {
        jdbcTemplate.update(UPSERT, provider, model, inputMicrosPerMillion, outputMicrosPerMillion,
                OffsetDateTime.ofInstant(effectiveFrom, ZoneOffset.UTC), provider, model);
    }
}
