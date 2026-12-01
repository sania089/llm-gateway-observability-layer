package com.gateway.proxy;

import com.gateway.cache.CacheLookup;
import com.gateway.cache.CacheStatus;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ProviderClient;

/**
 * An accepted call, validated and looked up in the cache but not yet answered. The split lets the controller
 * set response headers before any of a stream is written.
 */
public record ChatExchange(
        RequestRecorder.Call call, ChatRequest request, ProviderClient provider, CacheLookup cacheLookup) {

    public CacheStatus cacheStatus() {
        return cacheLookup.status();
    }
}
