package com.gateway.provider.compat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.provider.ProviderClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Adding another OpenAI-compatible provider is a YAML block under gateway.providers, not new code. */
@Configuration
class ProviderConfig {

    private static final Logger log = LoggerFactory.getLogger(ProviderConfig.class);

    /** Publishes resilience4j.circuitbreaker.* meters (state, calls, failure rate) tagged by provider name. */
    @Bean
    CircuitBreakerRegistry providerCircuitBreakers(CircuitBreakerProperties settings, MeterRegistry meterRegistry) {
        var registry = CircuitBreakerRegistry.of(ResilientProviderClient.circuitBreakerConfig(settings));
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    List<ProviderClient> providerClients(ProvidersProperties properties, CircuitBreakerRegistry circuitBreakers,
                                         ObjectMapper objectMapper, ProviderQuotaTracker quotaTracker,
                                         MeterRegistry meterRegistry) {
        return properties.providers().entrySet().stream()
                .<ProviderClient>map(entry -> new ResilientProviderClient(
                        new OpenAiCompatibleClient(entry.getKey(), entry.getValue(), objectMapper),
                        entry.getValue(), breakerFor(circuitBreakers, entry.getKey()), quotaTracker, meterRegistry))
                .toList();
    }

    private static CircuitBreaker breakerFor(CircuitBreakerRegistry registry, String provider) {
        var breaker = registry.circuitBreaker(provider);
        breaker.getEventPublisher().onStateTransition(ProviderConfig::logTransition);
        return breaker;
    }

    private static void logTransition(CircuitBreakerOnStateTransitionEvent event) {
        var transition = event.getStateTransition();
        if (transition.getToState() == CircuitBreaker.State.CLOSED) {
            log.info("Circuit for provider '{}' closed again: {}", event.getCircuitBreakerName(), transition);
        } else {
            log.warn("Circuit for provider '{}' changed: {}", event.getCircuitBreakerName(), transition);
        }
    }
}
