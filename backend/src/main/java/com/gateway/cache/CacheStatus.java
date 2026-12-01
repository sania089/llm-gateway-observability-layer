package com.gateway.cache;

/** Whether a response came from the cache; the value of the {@code x-gateway-cache} response header. */
public enum CacheStatus {
    HIT, MISS
}
