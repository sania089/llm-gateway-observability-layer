package com.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.gateway.provider.compat.CircuitBreakerProperties;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Binds the real application.yml, which building the records in Java would not exercise. */
class RoutingPropertiesBindingTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({RoutingProperties.class, CircuitBreakerProperties.class})
    static class BindingConfig {
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(BindingConfig.class);

    @Test
    void bindsCrossProviderFallbackChainsAndBreakerSettings() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            var routing = context.getBean(RoutingProperties.class);

            assertThat(routing.requestBudget()).isEqualTo(Duration.ofSeconds(90));
            assertThat(routing.find("gemini-3.5-flash-lite")).contains(new RoutingProperties.Model(
                    "gemini-3.5-flash-lite", 1_048_576, List.of("openai/gpt-oss-120b")));
            assertThat(routing.find("openai/gpt-oss-120b").orElseThrow().fallbacks())
                    .containsExactly("gemini-3.5-flash-lite");
            assertThat(context.getBean(CircuitBreakerProperties.class))
                    .isEqualTo(new CircuitBreakerProperties(50, 10, 5, Duration.ofSeconds(30), 2));
        });
    }
}
