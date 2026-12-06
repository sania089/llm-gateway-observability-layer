package com.gateway.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.provider.ChatRequest;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Finds an earlier answer to a request worded differently. Each API key, model and set of sampling parameters
 * has a bounded Redis sorted set (newest last) whose members are {@code cacheKey|base64(vector)}; the answers
 * themselves stay in the exact cache, so TTLs and size limits apply to them as before. It fails open.
 */
@Component
public class SemanticCache {

    private static final Logger log = LoggerFactory.getLogger(SemanticCache.class);
    private static final String ERRORS_METRIC = "gateway.cache.errors";
    private static final char SEPARATOR = '|';
    /** Text beyond this adds cost and little meaning to the embedding. */
    private static final int MAX_EMBEDDED_CHARS = 8_000;

    /** The vector of a request and the set it belongs in, kept so a stored answer can be indexed without a second embedding call. */
    public record Embedded(String scope, float[] vector) {
    }

    private final SemanticCacheProperties settings;
    private final EmbeddingClient embeddings;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public SemanticCache(SemanticCacheProperties settings, EmbeddingClient embeddings, StringRedisTemplate redis,
                         ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this.settings = settings;
        this.embeddings = embeddings;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    boolean isActive() {
        return settings.enabled() && embeddings.isAvailable();
    }

    Optional<Embedded> embed(UUID apiKeyId, ChatRequest request) {
        return embeddings.embed(textOf(request))
                .map(vector -> new Embedded(CacheKeys.semanticScope(apiKeyId, request, objectMapper), vector));
    }

    /** The exact-cache key of the most similar earlier request, if it is similar enough. */
    Optional<String> findSimilar(Embedded query) {
        try {
            var members = redis.opsForZSet().reverseRange(query.scope(), 0, settings.maxEntriesPerKey() - 1L);
            if (members == null) {
                return Optional.empty();
            }
            String best = null;
            double bestSimilarity = settings.similarityThreshold();
            for (String member : members) {
                double similarity = dot(query.vector(), decode(member));
                if (similarity >= bestSimilarity) {
                    best = member.substring(0, member.indexOf(SEPARATOR));
                    bestSimilarity = similarity;
                }
            }
            return Optional.ofNullable(best);
        } catch (DataAccessException | IllegalArgumentException ex) {
            recordError("read", ex);
            return Optional.empty();
        }
    }

    /** Indexes an answer that was just stored in the exact cache under {@code cacheKey}. */
    void remember(Embedded embedded, String cacheKey, Duration ttl) {
        try {
            var zset = redis.opsForZSet();
            zset.add(embedded.scope(), cacheKey + SEPARATOR + encode(embedded.vector()), System.currentTimeMillis());
            zset.removeRange(embedded.scope(), 0, -(settings.maxEntriesPerKey() + 1L));
            redis.expire(embedded.scope(), ttl);
        } catch (DataAccessException ex) {
            recordError("store", ex);
        }
    }

    static String textOf(ChatRequest request) {
        var text = new StringBuilder();
        request.messages().forEach(message -> text.append(message.role()).append(": ")
                .append(message.content()).append('\n'));
        return text.length() > MAX_EMBEDDED_CHARS ? text.substring(0, MAX_EMBEDDED_CHARS) : text.toString();
    }

    static double dot(float[] left, float[] right) {
        if (left.length != right.length) {
            return -1;
        }
        double sum = 0;
        for (int i = 0; i < left.length; i++) {
            sum += (double) left[i] * right[i];
        }
        return sum;
    }

    static String encode(float[] vector) {
        var buffer = ByteBuffer.allocate(vector.length * Float.BYTES);
        buffer.asFloatBuffer().put(vector);
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    static float[] decode(String member) {
        byte[] bytes = Base64.getDecoder()
                .decode(member.substring(member.indexOf(SEPARATOR) + 1).getBytes(StandardCharsets.US_ASCII));
        var vector = new float[bytes.length / Float.BYTES];
        ByteBuffer.wrap(bytes).asFloatBuffer().get(vector);
        return vector;
    }

    private void recordError(String operation, Exception ex) {
        meterRegistry.counter(ERRORS_METRIC, "operation", "semantic_" + operation).increment();
        log.warn("Semantic cache {} failed: {}", operation, ex.getClass().getSimpleName());
    }
}
