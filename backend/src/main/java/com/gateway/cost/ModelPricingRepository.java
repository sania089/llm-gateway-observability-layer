package com.gateway.cost;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ModelPricingRepository {

    private static final String FIND_ALL = """
            SELECT provider, model, input_micros_per_million, output_micros_per_million, effective_from
            FROM model_pricing""";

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
}
