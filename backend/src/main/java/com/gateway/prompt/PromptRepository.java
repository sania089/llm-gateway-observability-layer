package com.gateway.prompt;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.provider.ChatMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Each write is a single statement, so it is atomic without a surrounding transaction. */
@Repository
public class PromptRepository {

    private static final String INSERT_VERSION_FROM_TARGET = """
            INSERT INTO prompt_versions (prompt_id, version, template, variables, created_by, created_at)
            SELECT id, latest_version, ?::jsonb, ?, ?, now() FROM target
            RETURNING version, template, variables, created_by, created_at""";
    private static final String CREATE = """
            WITH target AS (
                INSERT INTO prompts (name, latest_version, created_at) VALUES (?, 1, now())
                ON CONFLICT (name) DO NOTHING
                RETURNING id, latest_version)
            """ + INSERT_VERSION_FROM_TARGET;
    /** The update locks the prompt row, so concurrent calls get consecutive version numbers. */
    private static final String ADD_VERSION = """
            WITH target AS (
                UPDATE prompts SET latest_version = latest_version + 1 WHERE name = ?
                RETURNING id, latest_version)
            """ + INSERT_VERSION_FROM_TARGET;

    private static final String SELECT_VERSION = """
            SELECT v.version, v.template, v.variables, v.created_by, v.created_at
            FROM prompts p JOIN prompt_versions v ON v.prompt_id = p.id
            """;
    private static final String FIND_VERSION = SELECT_VERSION + "WHERE p.name = ? AND v.version = ?";
    private static final String FIND_BY_ALIAS = SELECT_VERSION + """
            JOIN prompt_aliases a ON a.prompt_id = v.prompt_id AND a.version = v.version
            WHERE p.name = ? AND a.alias = ?""";
    private static final String LIST_VERSIONS =
            SELECT_VERSION + "WHERE p.name = ? ORDER BY v.version DESC LIMIT ? OFFSET ?";

    private static final String FIND_PROMPT = "SELECT name, latest_version, created_at FROM prompts WHERE name = ?";
    private static final String LIST_PROMPTS =
            "SELECT name, latest_version, created_at FROM prompts ORDER BY name LIMIT ? OFFSET ?";

    private static final String LIST_ALIASES = """
            SELECT a.alias, a.version, a.previous_version, a.updated_at
            FROM prompts p JOIN prompt_aliases a ON a.prompt_id = p.id
            WHERE p.name = ? ORDER BY a.alias""";
    /** Pointing an alias at the version it already has keeps what a rollback would return to. */
    private static final String PROMOTE = """
            INSERT INTO prompt_aliases (prompt_id, alias, version, updated_at)
            SELECT p.id, ?, v.version, now()
            FROM prompts p JOIN prompt_versions v ON v.prompt_id = p.id
            WHERE p.name = ? AND v.version = ?
            ON CONFLICT (prompt_id, alias) DO UPDATE SET
                previous_version = CASE WHEN prompt_aliases.version = excluded.version
                                        THEN prompt_aliases.previous_version
                                        ELSE prompt_aliases.version END,
                version = excluded.version,
                updated_at = excluded.updated_at
            RETURNING alias, version, previous_version, updated_at""";
    private static final String ROLL_BACK = """
            UPDATE prompt_aliases a
            SET version = a.previous_version, previous_version = NULL, updated_at = now()
            FROM prompts p
            WHERE p.id = a.prompt_id AND p.name = ? AND a.alias = ? AND a.previous_version IS NOT NULL
            RETURNING a.alias, a.version, a.previous_version, a.updated_at""";

    private static final TypeReference<List<ChatMessage>> MESSAGES = new TypeReference<>() { };
    private static final RowMapper<PromptSummary> PROMPT = (rs, rowNum) ->
            new PromptSummary(rs.getString("name"), rs.getInt("latest_version"), instant(rs, "created_at"));
    private static final RowMapper<PromptAlias> ALIAS = (rs, rowNum) -> new PromptAlias(rs.getString("alias"),
            rs.getInt("version"), rs.getObject("previous_version", Integer.class), instant(rs, "updated_at"));

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    PromptRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** Creates the prompt with its version 1; empty when the name is taken. */
    Optional<PromptVersion> create(String name, List<ChatMessage> messages, List<String> variables,
                                   String createdBy) {
        return insertVersion(CREATE, name, messages, variables, createdBy);
    }

    /** Empty when there is no such prompt. */
    Optional<PromptVersion> addVersion(String name, List<ChatMessage> messages, List<String> variables,
                                       String createdBy) {
        return insertVersion(ADD_VERSION, name, messages, variables, createdBy);
    }

    Optional<PromptSummary> findPrompt(String name) {
        return jdbcTemplate.query(FIND_PROMPT, PROMPT, name).stream().findFirst();
    }

    List<PromptSummary> listPrompts(int limit, int offset) {
        return jdbcTemplate.query(LIST_PROMPTS, PROMPT, limit, offset);
    }

    Optional<PromptVersion> findVersion(String name, int version) {
        return jdbcTemplate.query(FIND_VERSION, versionMapper(), name, version).stream().findFirst();
    }

    Optional<PromptVersion> findByAlias(String name, String alias) {
        return jdbcTemplate.query(FIND_BY_ALIAS, versionMapper(), name, alias).stream().findFirst();
    }

    List<PromptVersion> listVersions(String name, int limit, int offset) {
        return jdbcTemplate.query(LIST_VERSIONS, versionMapper(), name, limit, offset);
    }

    List<PromptAlias> listAliases(String name) {
        return jdbcTemplate.query(LIST_ALIASES, ALIAS, name);
    }

    /** Empty when the prompt has no such version. */
    Optional<PromptAlias> promote(String name, String alias, int version) {
        return jdbcTemplate.query(PROMOTE, ALIAS, alias, name, version).stream().findFirst();
    }

    /** Empty when the alias does not exist or has nothing to return to. */
    Optional<PromptAlias> rollBack(String name, String alias) {
        return jdbcTemplate.query(ROLL_BACK, ALIAS, name, alias).stream().findFirst();
    }

    private Optional<PromptVersion> insertVersion(String sql, String name, List<ChatMessage> messages,
                                                  List<String> variables, String createdBy) {
        String template = toJson(messages);
        PreparedStatementCreator insert = connection -> {
            var statement = connection.prepareStatement(sql);
            statement.setString(1, name);
            statement.setString(2, template);
            statement.setArray(3, connection.createArrayOf("text", variables.toArray()));
            statement.setString(4, createdBy);
            return statement;
        };
        return jdbcTemplate.query(insert, versionMapper()).stream().findFirst();
    }

    private RowMapper<PromptVersion> versionMapper() {
        return (rs, rowNum) -> new PromptVersion(rs.getInt("version"), fromJson(rs.getString("template")),
                List.of((String[]) rs.getArray("variables").getArray()), rs.getString("created_by"),
                instant(rs, "created_at"));
    }

    private String toJson(List<ChatMessage> messages) {
        try {
            return objectMapper.writeValueAsString(messages);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Chat messages must be serializable", ex);
        }
    }

    private List<ChatMessage> fromJson(String template) {
        try {
            return objectMapper.readValue(template, MESSAGES);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("A stored prompt template is not a list of messages", ex);
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
