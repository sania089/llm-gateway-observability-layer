package com.gateway.ratelimit;

import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.distributed.proxy.optimization.Optimizations;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.stereotype.Component;

/** The per-minute token buckets of every API key, held in Redis by Bucket4j so all instances share them. */
@Component
class TokenBuckets {

    /** What a bucket counts; also the suffix of the {@code x-ratelimit-*} headers. */
    enum Kind {
        REQUESTS, TOKENS;

        String label() {
            return name().toLowerCase();
        }
    }

    private static final String KEY_PREFIX = "gw:v1:rate:";
    private static final Duration PERIOD = Duration.ofMinutes(1);
    /** How long an idle bucket outlives its refill; a full bucket and a missing one behave the same. */
    private static final Duration IDLE_MARGIN = Duration.ofSeconds(10);

    private static final int MAX_CACHED_BUCKETS = 10_000;

    private final LettuceConnectionFactory connectionFactory;
    /** Handles only, the state is in Redis. Reused because batching works per handle. */
    private final Map<String, BucketProxy> buckets = new ConcurrentHashMap<>();
    private volatile ProxyManager<String> proxyManager;

    TokenBuckets(LettuceConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    /** Takes {@code amount} only if the bucket holds that much; {@code amount} must not exceed the limit. */
    ConsumptionProbe tryConsume(UUID apiKeyId, Kind kind, long limitPerMinute, long amount) {
        return withBucket(apiKeyId, kind, limitPerMinute, bucket -> bucket.tryConsumeAndReturnRemaining(amount));
    }

    /** Corrects an earlier consumption: a positive {@code extra} takes more (into debt), a negative one refunds. */
    void adjust(UUID apiKeyId, Kind kind, long limitPerMinute, long extra) {
        if (extra == 0) {
            return;
        }
        withBucket(apiKeyId, kind, limitPerMinute, bucket -> {
            if (extra > 0) {
                return bucket.consumeIgnoringRateLimits(extra);
            }
            bucket.addTokens(-extra);
            return 0L;
        });
    }

    private <T> T withBucket(UUID apiKeyId, Kind kind, long limit, Function<BucketProxy, T> action) {
        // The limit is part of the key, so changing a key's limit starts a fresh bucket of the new size.
        String key = KEY_PREFIX + apiKeyId + ":" + kind.label() + ":" + limit;
        try {
            return action.apply(bucket(key, limit));
        } catch (RuntimeException ex) {
            // Lettuce and Bucket4j have no common exception type for "Redis is unusable".
            throw new LimiterUnavailableException(ex);
        }
    }

    /**
     * Concurrent calls on one bucket are batched into a single Redis round trip. Without that, a busy key's
     * compare-and-swap updates keep colliding until they time out, which looks like Redis being down.
     */
    private BucketProxy bucket(String key, long limit) {
        if (buckets.size() >= MAX_CACHED_BUCKETS) {
            buckets.clear();
        }
        return buckets.computeIfAbsent(key, absent -> {
            var configuration = BucketConfiguration.builder()
                    .addLimit(bandwidth -> bandwidth.capacity(limit).refillGreedy(limit, PERIOD))
                    .build();
            return proxyManager().builder()
                    .withOptimization(Optimizations.batching())
                    .build(absent, () -> configuration);
        });
    }

    /** Connects on first use, so the gateway can start while Redis is down; a failed attempt is retried. */
    private ProxyManager<String> proxyManager() {
        if (proxyManager == null) {
            synchronized (this) {
                if (proxyManager == null) {
                    proxyManager = connect();
                }
            }
        }
        return proxyManager;
    }

    private ProxyManager<String> connect() {
        var client = (RedisClient) connectionFactory.getRequiredNativeClient();
        var connection = client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
        var timeout = Duration.ofMillis(connectionFactory.getTimeout());
        connection.setTimeout(timeout);
        return Bucket4jLettuce.casBasedBuilder(connection)
                .requestTimeout(timeout)
                .expirationAfterWrite(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(IDLE_MARGIN))
                .build();
    }
}
