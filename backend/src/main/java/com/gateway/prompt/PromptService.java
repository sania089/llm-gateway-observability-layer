package com.gateway.prompt;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The prompt registry. Every lookup reads Postgres, so promoting or rolling back an alias applies to the next
 * request on every instance.
 */
@Service
public class PromptService {

    static final String NAME_REGEX = "[a-z0-9][a-z0-9._-]{0,63}";
    /** Starts with a letter, so an alias is never mistaken for a version number. */
    static final String ALIAS_REGEX = "[a-z][a-z0-9_-]{0,31}";
    private static final Pattern REFERENCE =
            Pattern.compile("(" + NAME_REGEX + ")@(?:([1-9][0-9]{0,8})|(" + ALIAS_REGEX + "))");

    private final PromptRepository repository;

    public PromptService(PromptRepository repository) {
        this.repository = repository;
    }

    /**
     * Renders the prompt a request names ({@code name@alias} or {@code name@version}) into messages placed before
     * the request's own. A request that names no prompt is returned unchanged.
     */
    public PromptResolution resolve(ChatRequest request, int maxCharacters) {
        if (request.prompt() == null) {
            return new PromptResolution(request, Optional.empty());
        }
        var reference = REFERENCE.matcher(request.prompt());
        if (!reference.matches()) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", "invalid_prompt_reference",
                    "A prompt is referenced as name@alias or name@version, for example support-bot@prod");
        }
        String name = reference.group(1);
        var found = reference.group(2) == null
                ? repository.findByAlias(name, reference.group(3))
                : repository.findVersion(name, Integer.parseInt(reference.group(2)));
        var version = found.orElseThrow(() -> notFound("No prompt matches '" + request.prompt() + "'"));
        Map<String, String> values = Objects.requireNonNullElse(request.variables(), Map.of());
        var messages = new ArrayList<>(PromptTemplate.render(version, values, maxCharacters));
        messages.addAll(request.messages());
        return new PromptResolution(request.withRenderedPrompt(messages),
                Optional.of(new PromptRef(name, version.version())));
    }

    PromptVersion create(String name, List<ChatMessage> messages, String createdBy) {
        return repository.create(name, messages, PromptTemplate.variables(messages), createdBy)
                .orElseThrow(() -> conflict("prompt_exists", "A prompt named '" + name + "' already exists"));
    }

    PromptVersion addVersion(String name, List<ChatMessage> messages, String createdBy) {
        return repository.addVersion(name, messages, PromptTemplate.variables(messages), createdBy)
                .orElseThrow(() -> unknownPrompt(name));
    }

    List<PromptSummary> list(int limit, int offset) {
        return repository.listPrompts(limit, offset);
    }

    PromptSummary get(String name) {
        return repository.findPrompt(name).orElseThrow(() -> unknownPrompt(name));
    }

    List<PromptAlias> aliases(String name) {
        return repository.listAliases(name);
    }

    List<PromptVersion> versions(String name, int limit, int offset) {
        get(name);
        return repository.listVersions(name, limit, offset);
    }

    PromptVersion version(String name, int version) {
        return repository.findVersion(name, version).orElseThrow(() -> unknownVersion(name, version));
    }

    /** Creates the alias or moves it. */
    PromptAlias promote(String name, String alias, int version) {
        return repository.promote(name, alias, version).orElseThrow(() -> unknownVersion(name, version));
    }

    /** Returns the alias to the version it pointed at before its last move. */
    PromptAlias rollBack(String name, String alias) {
        return repository.rollBack(name, alias).orElseThrow(() ->
                repository.listAliases(name).stream().anyMatch(existing -> existing.alias().equals(alias))
                        ? conflict("nothing_to_roll_back", "The alias '" + alias + "' has no earlier version")
                        : notFound("The prompt '" + name + "' has no alias '" + alias + "'"));
    }

    private static GatewayException unknownPrompt(String name) {
        return notFound("No prompt is named '" + name + "'");
    }

    private static GatewayException unknownVersion(String name, int version) {
        return notFound("The prompt '" + name + "' has no version " + version);
    }

    private static GatewayException notFound(String message) {
        return new GatewayException(HttpStatus.NOT_FOUND, "invalid_request_error", "prompt_not_found", message);
    }

    private static GatewayException conflict(String code, String message) {
        return new GatewayException(HttpStatus.CONFLICT, "invalid_request_error", code, message);
    }
}
