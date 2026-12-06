package com.gateway.cache;

import com.gateway.provider.ChatResponse;
import java.time.Duration;
import java.util.Optional;

/** The result of looking a request up: the cached answer if there is one, and where a new answer may be stored. */
public record CacheLookup(Optional<ChatResponse> hit, Optional<Slot> slot) {

    /** {@code embedded} is present when the semantic cache is on, so the stored answer can be indexed by meaning. */
    public record Slot(String key, Duration ttl, Optional<SemanticCache.Embedded> embedded) {

        public Slot(String key, Duration ttl) {
            this(key, ttl, Optional.empty());
        }
    }

    /** The cache plays no part in this request. */
    public static CacheLookup disabled() {
        return new CacheLookup(Optional.empty(), Optional.empty());
    }

    public CacheStatus status() {
        return hit.isPresent() ? CacheStatus.HIT : CacheStatus.MISS;
    }
}
