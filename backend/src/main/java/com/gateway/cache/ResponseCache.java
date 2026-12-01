package com.gateway.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Exact-match response cache in Redis, private to each API key. It fails open: when Redis or an entry is
 * unusable the request goes to the provider. Logs never contain prompts, completions or cache entries.
 *
 * <p>The hit rate is {@code hit / (hit + miss)} of {@code gateway.cache.requests}; requests that were not
 * allowed to read the cache are counted as {@code bypass}.
 */
@Component
public class ResponseCache {

    private static final Logger log = LoggerFactory.getLogger(ResponseCache.class);
    private static final String REQUESTS_METRIC = "gateway.cache.requests";
    private static final String ERRORS_METRIC = "gateway.cache.errors";
    /** Other endings, such as a content filter, may not repeat and so are not worth replaying. */
    private static final Set<String> COMPLETE_FINISH_REASONS = Set.of("stop", "length");

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final CacheProperties properties;
    private final MeterRegistry meterRegistry;

    public ResponseCache(StringRedisTemplate redis, ObjectMapper objectMapper, CacheProperties properties,
                         MeterRegistry meterRegistry) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    /** {@code request} must be the one that would be sent upstream, with gateway defaults already applied. */
    public CacheLookup lookup(ApiKeyPrincipal caller, ChatRequest request, CacheDirectives directives) {
        Duration ttl = caller.cacheTtl().orElse(properties.defaultTtl());
        if (!properties.enabled() || !ttl.isPositive()) {
            count("bypass");
            return CacheLookup.disabled();
        }
        var slot = new CacheLookup.Slot(CacheKeys.of(caller.id(), request, objectMapper), ttl);
        Optional<ChatResponse> hit = directives.mayRead() ? read(slot.key()) : Optional.empty();
        count(!directives.mayRead() ? "bypass" : hit.isPresent() ? "hit" : "miss");
        return new CacheLookup(hit, directives.mayStore() ? Optional.of(slot) : Optional.empty());
    }

    /** Stores a complete answer for later requests; anything partial or oversized is ignored. */
    public void store(CacheLookup lookup, ChatResponse response) {
        if (lookup.slot().isEmpty() || !isComplete(response)) {
            return;
        }
        var slot = lookup.slot().get();
        try {
            String json = objectMapper.writeValueAsString(response);
            if (json.length() <= properties.maxEntryChars()) {
                redis.opsForValue().set(slot.key(), json, slot.ttl());
            }
        } catch (DataAccessException | JsonProcessingException ex) {
            recordError("store", ex);
        }
    }

    /** A collector for a streamed answer, so that it can be stored once it is complete. */
    public StreamAssembler assembler(CacheLookup lookup) {
        return new StreamAssembler(lookup.slot().isPresent() ? properties.maxEntryChars() : 0);
    }

    private Optional<ChatResponse> read(String key) {
        try {
            String json = redis.opsForValue().get(key);
            return json == null ? Optional.empty() : Optional.of(objectMapper.readValue(json, ChatResponse.class));
        } catch (DataAccessException | JsonProcessingException ex) {
            recordError("read", ex);
            return Optional.empty();
        }
    }

    private static boolean isComplete(ChatResponse response) {
        return response.choices() != null && !response.choices().isEmpty()
                && response.choices().stream().allMatch(choice -> choice.message() != null
                        && choice.message().content() != null
                        && !choice.message().content().isEmpty()
                        && choice.finishReason() != null
                        && COMPLETE_FINISH_REASONS.contains(choice.finishReason()));
    }

    private void count(String result) {
        meterRegistry.counter(REQUESTS_METRIC, "result", result).increment();
    }

    // Only the exception type is logged: parser messages can quote the cached text.
    private void recordError(String operation, Exception ex) {
        meterRegistry.counter(ERRORS_METRIC, "operation", operation).increment();
        log.warn("Response cache {} failed: {}", operation, ex.getClass().getSimpleName());
    }
}
