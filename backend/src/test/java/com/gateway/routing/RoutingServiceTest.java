package com.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.ProviderClient;
import com.gateway.provider.compat.ProviderProperties;
import com.gateway.provider.compat.ProvidersProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RoutingServiceTest {

    private static final ProviderClient GEMINI = provider("gemini", "gemini-");
    private static final ProviderClient GROQ = provider("groq", "openai/");

    private final RouteOverrideRepository overrides = mock(RouteOverrideRepository.class);

    private static ProviderClient provider(String name, String prefix) {
        return new ProviderClient() {
            @Override public String name() { return name; }
            @Override public boolean supports(String model) { return model.startsWith(prefix); }
            @Override public ChatResponse chat(ChatRequest request) { throw new UnsupportedOperationException(); }
            @Override public void streamChat(ChatRequest request, Consumer<ChatChunk> onChunk) { }
        };
    }

    private RoutingService serviceWith(List<RoutingProperties.Model> models, long groqTokensPerMinute) {
        var groqSettings = new ProviderProperties("http://groq", "k", Duration.ofSeconds(1), Duration.ofSeconds(1),
                List.of("openai/"), null, null, null, null, null, null,
                new ProviderProperties.Quota(0, groqTokensPerMinute, 0, null));
        return new RoutingService(List.of(GEMINI, GROQ), new RoutingProperties(Duration.ofMinutes(1), models),
                new ProvidersProperties(Map.of("groq", groqSettings)), overrides);
    }

    private RoutingService serviceWith(RoutingProperties.Model... models) {
        return serviceWith(List.of(models), 0);
    }

    /** About {@code promptTokens} prompt tokens (4 characters each) plus {@code maxTokens}. */
    private static ChatRequest request(String model, int promptTokens, int maxTokens) {
        return new ChatRequest(model, List.of(new ChatMessage("user", "x".repeat(promptTokens * 4))),
                null, null, maxTokens, null, null, null, null);
    }

    private static List<String> models(List<Target> targets) {
        return targets.stream().map(Target::model).toList();
    }

    @Test
    void plansTheRequestedModelFirstThenItsConfiguredFallbacksInOrder() {
        var service = serviceWith(new RoutingProperties.Model("gemini-a", null,
                List.of("openai/gpt-oss-120b", "gemini-b")));

        var targets = service.plan(request("gemini-a", 10, 10));

        assertThat(models(targets)).containsExactly("gemini-a", "openai/gpt-oss-120b", "gemini-b");
        assertThat(targets.get(1).provider()).isSameAs(GROQ);
    }

    @Test
    void usesTheAdminOverrideInsteadOfTheConfiguredChain() {
        var service = serviceWith(new RoutingProperties.Model("gemini-a", null, List.of("openai/gpt-oss-120b")));
        when(overrides.findFallbacks("gemini-a")).thenReturn(Optional.of(List.of("gemini-b")));

        assertThat(models(service.plan(request("gemini-a", 10, 10)))).containsExactly("gemini-a", "gemini-b");
        assertThat(service.route("gemini-a")).isEqualTo(new RoutingService.Route("gemini-a", List.of("gemini-b"), true));
    }

    @Test
    void listsConfiguredAndOverriddenRoutesByModelName() {
        var service = serviceWith(new RoutingProperties.Model("gemini-a", null, List.of("openai/gpt-oss-120b")),
                new RoutingProperties.Model("openai/gpt-oss-120b", null, List.of("gemini-a")));
        when(overrides.findAll()).thenReturn(Map.of("gemini-a", List.of("gemini-b"), "gemini-z", List.of()));

        assertThat(service.routes(10, 0)).containsExactly(
                new RoutingService.Route("gemini-a", List.of("gemini-b"), true),
                new RoutingService.Route("gemini-z", List.of(), true),
                new RoutingService.Route("openai/gpt-oss-120b", List.of("gemini-a"), false));
        assertThat(service.routes(1, 1)).extracting(RoutingService.Route::model).containsExactly("gemini-z");
    }

    @Test
    void anEmptyOverrideTurnsFallbackOff() {
        var service = serviceWith(new RoutingProperties.Model("gemini-a", null, List.of("openai/gpt-oss-120b")));
        when(overrides.findFallbacks("gemini-a")).thenReturn(Optional.of(List.of()));

        assertThat(models(service.plan(request("gemini-a", 10, 10)))).containsExactly("gemini-a");
    }

    @Test
    void skipsFallbacksThatNoProviderServes() {
        var service = serviceWith(new RoutingProperties.Model("gemini-a", null, List.of("mystery-1", "gemini-b")));

        assertThat(models(service.plan(request("gemini-a", 10, 10)))).containsExactly("gemini-a", "gemini-b");
    }

    @Test
    void leavesOutATargetWhoseContextWindowIsTooSmallForTheRequest() {
        var service = serviceWith(
                new RoutingProperties.Model("gemini-small", 1_000, List.of("gemini-big")),
                new RoutingProperties.Model("gemini-big", 100_000, List.of()));

        assertThat(models(service.plan(request("gemini-small", 900, 200)))).containsExactly("gemini-big");
        assertThat(models(service.plan(request("gemini-small", 700, 200))))
                .containsExactly("gemini-small", "gemini-big");
    }

    @Test
    void leavesOutAProviderWhosePerMinuteTokenQuotaIsSmallerThanTheRequest() {
        var service = serviceWith(List.of(new RoutingProperties.Model("gemini-a", null,
                List.of("openai/gpt-oss-120b"))), 8_000);

        assertThat(models(service.plan(request("gemini-a", 7_000, 2_000)))).containsExactly("gemini-a");
        assertThat(models(service.plan(request("gemini-a", 5_000, 2_000))))
                .containsExactly("gemini-a", "openai/gpt-oss-120b");
    }

    @Test
    void rejectsWith413WhenNoTargetCanTakeTheRequest() {
        var service = serviceWith(new RoutingProperties.Model("gemini-small", 1_000, List.of()));

        assertThatThrownBy(() -> service.plan(request("gemini-small", 2_000, 10)))
                .isInstanceOfSatisfying(GatewayException.class, ex -> {
                    assertThat(ex.status()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
                    assertThat(ex.code()).isEqualTo("context_length_exceeded");
                });
    }

    @Test
    void rejectsAModelNoProviderServesWith404() {
        assertThatThrownBy(() -> serviceWith().plan(request("mystery-1", 10, 10)))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("model_not_found"));
    }

    @Test
    void savesAValidOverride() {
        var route = serviceWith().override("gemini-a", List.of("openai/gpt-oss-120b"));

        assertThat(route).isEqualTo(new RoutingService.Route("gemini-a", List.of("openai/gpt-oss-120b"), true));
        verify(overrides).save("gemini-a", List.of("openai/gpt-oss-120b"));
    }

    @Test
    void refusesAnOverrideWithAnUnknownRepeatedOrSelfReferencingModel() {
        var service = serviceWith();

        assertThatThrownBy(() -> service.override("gemini-a", List.of("mystery-1")))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("model_not_found"));
        assertThatThrownBy(() -> service.override("gemini-a", List.of("gemini-a")))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("invalid_fallbacks"));
        assertThatThrownBy(() -> service.override("gemini-a", List.of("gemini-b", "gemini-b")))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("invalid_fallbacks"));
        verify(overrides, never()).save(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
