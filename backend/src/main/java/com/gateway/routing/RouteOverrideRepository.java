package com.gateway.routing;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Fallback chains set through the admin API; one replaces the YAML chain of its model. */
@Repository
public class RouteOverrideRepository {

    private static final String FIND = "SELECT fallbacks FROM model_routes WHERE model = ?";
    private static final String UPSERT = """
            INSERT INTO model_routes (model, fallbacks, updated_at) VALUES (?, ?, now())
            ON CONFLICT (model) DO UPDATE SET fallbacks = excluded.fallbacks, updated_at = excluded.updated_at""";
    private static final String FIND_ALL = "SELECT model, fallbacks FROM model_routes";
    private static final String DELETE = "DELETE FROM model_routes WHERE model = ?";

    private final JdbcTemplate jdbcTemplate;

    RouteOverrideRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    Optional<List<String>> findFallbacks(String model) {
        return jdbcTemplate.query(FIND, (rs, rowNum) -> toList(rs.getArray("fallbacks")), model)
                .stream().findFirst();
    }

    /** Every override by model; there is at most one per model, and admins create them one at a time. */
    Map<String, List<String>> findAll() {
        var all = new TreeMap<String, List<String>>();
        jdbcTemplate.query(FIND_ALL, rs -> {
            all.put(rs.getString("model"), toList(rs.getArray("fallbacks")));
        });
        return all;
    }

    void save(String model, List<String> fallbacks) {
        jdbcTemplate.update(UPSERT, statement -> {
            statement.setString(1, model);
            statement.setArray(2, statement.getConnection().createArrayOf("text", fallbacks.toArray()));
        });
    }

    /** False when the model had no override. */
    boolean delete(String model) {
        return jdbcTemplate.update(DELETE, model) > 0;
    }

    private static List<String> toList(Array array) throws SQLException {
        return Arrays.stream((String[]) array.getArray()).toList();
    }
}
