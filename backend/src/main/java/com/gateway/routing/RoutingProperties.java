package com.gateway.routing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code requestBudget} is the total time one request may spend on retries and fallbacks. {@code models} holds
 * what the gateway knows about a model: its context window in tokens (absent = assumed to fit any request) and the
 * ordered fallback chain used when its provider fails. The admin API can override a chain without a deploy.
 */
@Validated
@ConfigurationProperties("gateway.routing")
public record RoutingProperties(@NotNull Duration requestBudget, List<@Valid Model> models) {

    public record Model(@NotBlank String name, @Min(1) Integer contextWindow, List<@NotBlank String> fallbacks) {

        public Model {
            fallbacks = fallbacks == null ? List.of() : List.copyOf(fallbacks);
        }
    }

    public RoutingProperties {
        models = models == null ? List.of() : List.copyOf(models);
    }

    Optional<Model> find(String model) {
        return models.stream().filter(entry -> entry.name().equals(model)).findFirst();
    }
}
