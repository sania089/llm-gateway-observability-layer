package com.gateway.routing;

import com.gateway.common.error.GatewayException;
import com.gateway.cost.TokenEstimator;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ProviderClient;
import com.gateway.provider.compat.ProvidersProperties;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Decides where a request may go: the requested model first, then its fallback chain (an admin override, or else
 * the configured chain). Targets that cannot take the request are left out, so a request too big for its model
 * goes straight to a fallback that can take it.
 */
@Service
public class RoutingService {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);

    /** A model's fallback chain, and whether it comes from an admin override rather than the configuration. */
    public record Route(String model, List<String> fallbacks, boolean overridden) {
    }

    private final List<ProviderClient> providers;
    private final RoutingProperties properties;
    private final ProvidersProperties providerSettings;
    private final RouteOverrideRepository overrides;

    public RoutingService(List<ProviderClient> providers, RoutingProperties properties, ProvidersProperties providerSettings,
                   RouteOverrideRepository overrides) {
        this.providers = List.copyOf(providers);
        this.properties = properties;
        this.providerSettings = providerSettings;
        this.overrides = overrides;
    }

    public Optional<ProviderClient> providerFor(String model) {
        return providers.stream().filter(provider -> provider.supports(model)).findFirst();
    }

    /** {@code request} must already have {@code max_tokens}. Never returns an empty list. */
    public List<Target> plan(ChatRequest request) {
        requireProvider(request.model());
        int neededTokens = TokenEstimator.estimate(request.inputCharacters()) + request.maxTokens();
        var targets = Stream.concat(Stream.of(request.model()), route(request.model()).fallbacks().stream())
                .distinct()
                .flatMap(model -> providerFor(model).map(provider -> new Target(model, provider)).stream())
                .filter(target -> fits(target, neededTokens))
                .toList();
        if (targets.isEmpty()) {
            throw new GatewayException(HttpStatus.PAYLOAD_TOO_LARGE, "invalid_request_error",
                    "context_length_exceeded", "The request needs about " + neededTokens
                    + " tokens, more than '" + request.model() + "' or any of its fallbacks can take");
        }
        return targets;
    }

    public Route route(String model) {
        return overrides.findFallbacks(model)
                .map(fallbacks -> new Route(model, fallbacks, true))
                .orElseGet(() -> new Route(model, configuredFallbacks(model), false));
    }

    /** The chain of every model that has a configured chain or an override, by model name. */
    public List<Route> routes(int limit, int offset) {
        var overridden = overrides.findAll();
        return Stream.concat(properties.models().stream().map(RoutingProperties.Model::name), overridden.keySet().stream())
                .distinct().sorted().skip(offset).limit(limit)
                .map(model -> new Route(model, overridden.getOrDefault(model, configuredFallbacks(model)),
                        overridden.containsKey(model)))
                .toList();
    }

    /** An empty chain is allowed: it turns fallback off for the model. */
    public Route override(String model, List<String> fallbacks) {
        requireProvider(model);
        fallbacks.forEach(this::requireProvider);
        if (fallbacks.contains(model) || fallbacks.stream().distinct().count() < fallbacks.size()) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", "invalid_fallbacks",
                    "A fallback chain must not repeat a model or contain the model itself");
        }
        overrides.save(model, fallbacks);
        return new Route(model, List.copyOf(fallbacks), true);
    }

    /** Returns to the configured chain. False when the model had no override. */
    public boolean removeOverride(String model) {
        return overrides.delete(model);
    }

    private List<String> configuredFallbacks(String model) {
        return properties.find(model).map(RoutingProperties.Model::fallbacks).orElse(List.of());
    }

    private void requireProvider(String model) {
        if (providerFor(model).isEmpty()) {
            throw new GatewayException(HttpStatus.NOT_FOUND, "invalid_request_error", "model_not_found",
                    "The model '" + model + "' is not supported");
        }
    }

    /**
     * A target fits when the request is within its context window and within its provider's tokens-per-minute
     * quota: the free tier refuses a single request larger than that, however long the gateway waits.
     */
    private boolean fits(Target target, int neededTokens) {
        var contextWindow = properties.find(target.model()).map(RoutingProperties.Model::contextWindow);
        if (contextWindow.isPresent() && neededTokens > contextWindow.get()) {
            return false;
        }
        long tokensPerMinute = Optional.ofNullable(providerSettings.providers().get(target.provider().name()))
                .map(settings -> settings.quota().tokensPerMinute())
                .orElse(0L);
        return tokensPerMinute <= 0 || neededTokens <= tokensPerMinute;
    }

    /** A chain naming a model no provider serves is a configuration mistake that would otherwise go unnoticed. */
    @EventListener(ApplicationReadyEvent.class)
    void warnAboutUnservableFallbacks() {
        properties.models().forEach(model -> model.fallbacks().stream()
                .filter(fallback -> providerFor(fallback).isEmpty())
                .forEach(fallback -> log.warn("Fallback '{}' of model '{}' matches no provider and will be skipped",
                        fallback, model.name())));
    }
}
