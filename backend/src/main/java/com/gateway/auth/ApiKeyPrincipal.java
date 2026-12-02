package com.gateway.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** The authenticated caller of a gateway request. {@code cacheTtlSeconds} is null when the key has no override. */
public record ApiKeyPrincipal(UUID id, String owner, Integer cacheTtlSeconds, ApiKeyLimits limits) {

    /** Request attribute under which the auth filter stores the caller for the controller. */
    public static final String REQUEST_ATTRIBUTE = "gateway.apiKeyPrincipal";

    /** This key's own cache lifetime; zero means its responses are not cached. */
    public Optional<Duration> cacheTtl() {
        return Optional.ofNullable(cacheTtlSeconds).map(Duration::ofSeconds);
    }
}
