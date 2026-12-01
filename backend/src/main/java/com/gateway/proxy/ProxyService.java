package com.gateway.proxy;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.ProviderClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ProxyService {

    private static final String METRIC_NAME = "gateway.provider.requests";

    private final List<ProviderClient> providers;
    private final MeterRegistry meterRegistry;
    private final ProxyProperties properties;
    private final RequestRecorder recorder;

    public ProxyService(List<ProviderClient> providers, MeterRegistry meterRegistry, ProxyProperties properties,
                        RequestRecorder recorder) {
        this.providers = List.copyOf(providers);
        this.meterRegistry = meterRegistry;
        this.properties = properties;
        this.recorder = recorder;
    }

    public ChatResponse chat(ChatRequest original, ApiKeyPrincipal caller) {
        var call = startCall(original.model(), caller);
        try {
            var request = enforceLimits(original);
            var provider = findProvider(request.model());
            var response = timed(provider, () -> provider.chat(request));
            recorder.success(call, tokensOf(request, response));
            return response;
        } catch (RuntimeException ex) {
            recorder.failure(call, ex, null);
            throw ex;
        }
    }

    /**
     * Streams chunks to {@code onChunk} and returns the token usage reported in the final chunk
     * (empty if the provider never sent one, e.g. the stream was aborted).
     */
    public Optional<ChatResponse.Usage> stream(ChatRequest original, ApiKeyPrincipal caller,
                                               Consumer<ChatChunk> onChunk) {
        var call = startCall(original.model(), caller);
        var tally = new StreamTally();
        try {
            var request = enforceLimits(original);
            streamFromProvider(request, tally, onChunk);
            // A completed stream was served even if it produced no chunks, so its prompt still counts.
            recorder.success(call, tally.tokens(request).orElseGet(() -> TokenCount.estimate(request, 0)));
            return tally.reportedUsage();
        } catch (RuntimeException ex) {
            // A stream cut off midway has already consumed tokens.
            recorder.failure(call, ex, tally.tokens(original).orElse(null));
            throw ex;
        }
    }

    private void streamFromProvider(ChatRequest request, StreamTally tally, Consumer<ChatChunk> onChunk) {
        var provider = findProvider(request.model());
        timed(provider, () -> {
            provider.streamChat(request, chunk -> {
                tally.add(chunk);
                onChunk.accept(chunk);
            });
            return null;
        });
    }

    private RequestRecorder.Call startCall(String model, ApiKeyPrincipal caller) {
        String providerName = lookupProvider(model).map(ProviderClient::name).orElse(null);
        return new RequestRecorder.Call(caller, model, providerName, Instant.now());
    }

    private static TokenCount tokensOf(ChatRequest request, ChatResponse response) {
        if (response.usage() != null) {
            return TokenCount.reported(response.usage());
        }
        return TokenCount.estimate(request, completionCharacters(response));
    }

    private static long completionCharacters(ChatResponse response) {
        if (response.choices() == null) {
            return 0;
        }
        return response.choices().stream()
                .map(ChatResponse.Choice::message)
                .filter(message -> message != null && message.content() != null)
                .mapToLong(message -> message.content().length())
                .sum();
    }

    /** Rejects oversized prompts and caps output so one request cannot drain a free-tier quota. */
    private ChatRequest enforceLimits(ChatRequest request) {
        if (request.inputCharacters() > properties.maxInputChars()) {
            throw new GatewayException(HttpStatus.PAYLOAD_TOO_LARGE, "invalid_request_error",
                    "request_too_large", "The prompt exceeds the gateway limit of "
                            + properties.maxInputChars() + " characters");
        }
        Integer requested = request.maxTokens();
        if (requested != null && requested < 1) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error",
                    "invalid_max_tokens", "max_tokens must be at least 1");
        }
        int cap = properties.maxOutputTokens();
        return requested == null || requested > cap ? request.withMaxTokens(cap) : request;
    }

    private Optional<ProviderClient> lookupProvider(String model) {
        return providers.stream().filter(provider -> provider.supports(model)).findFirst();
    }

    private ProviderClient findProvider(String model) {
        return lookupProvider(model)
                .orElseThrow(() -> new GatewayException(HttpStatus.NOT_FOUND, "invalid_request_error",
                        "model_not_found", "The model '" + model + "' is not supported"));
    }

    private <T> T timed(ProviderClient provider, Supplier<T> call) {
        var sample = Timer.start(meterRegistry);
        String outcome = "error";
        try {
            var result = call.get();
            outcome = "success";
            return result;
        } finally {
            sample.stop(Timer.builder(METRIC_NAME)
                    .tag("provider", provider.name())
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }
}
