package com.gateway.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.provider.ChatRequest;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Builds the Redis key of a request: a hash of the API key id and of everything sent upstream that can change
 * the answer. Streaming options only change how the answer is delivered, so they are left out. Message text is
 * hashed exactly as sent.
 */
final class CacheKeys {

    /** Bump the version when the cached format or the hashed fields change; old entries then simply expire. */
    private static final String PREFIX = "gw:v1:cache:";
    private static final String SEMANTIC_PREFIX = "gw:v1:sem:";

    private CacheKeys() {
    }

    private record Material(UUID apiKeyId, ChatRequest request) {
    }

    /** Requests that may share an answer: same key, model and sampling parameters, whatever the wording. */
    static String semanticScope(UUID apiKeyId, ChatRequest request, ObjectMapper objectMapper) {
        var withoutMessages = new ChatRequest(request.model(), List.of(), request.temperature(),
                request.topP(), request.maxTokens(), null, null, null, null);
        return SEMANTIC_PREFIX + hash(apiKeyId, withoutMessages, objectMapper);
    }

    static String of(UUID apiKeyId, ChatRequest request, ObjectMapper objectMapper) {
        // Listing every component means a new request field does not compile until it is placed here.
        var normalized = new ChatRequest(request.model(), request.messages(), request.temperature(),
                request.topP(), request.maxTokens(), null, null, null, null);
        return PREFIX + hash(apiKeyId, normalized, objectMapper);
    }

    private static String hash(UUID apiKeyId, ChatRequest normalized, ObjectMapper objectMapper) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(new Material(apiKeyId, normalized));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("A chat request must be serializable", ex);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the JDK", ex);
        }
    }
}
