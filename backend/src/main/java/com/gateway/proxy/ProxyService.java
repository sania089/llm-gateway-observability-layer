package com.gateway.proxy;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.cache.CacheDirectives;
import com.gateway.cache.ResponseCache;
import com.gateway.cache.StreamReplay;
import com.gateway.common.error.GatewayException;
import com.gateway.prompt.PromptService;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.ProviderClient;
import com.gateway.ratelimit.RateLimitService;
import com.gateway.ratelimit.Reservation;
import com.gateway.routing.RoutingService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ProxyService {

    static final String PROMPT_HEADER = "x-gateway-prompt";
    private static final String METRIC_NAME = "gateway.provider.requests";

    private final RoutingService routing;
    private final FallbackChain fallbacks;
    private final MeterRegistry meterRegistry;
    private final ProxyProperties properties;
    private final RequestRecorder recorder;
    private final ResponseCache cache;
    private final RateLimitService rateLimits;
    private final PromptService prompts;

    public ProxyService(RoutingService routing, FallbackChain fallbacks, MeterRegistry meterRegistry,
                        ProxyProperties properties, RequestRecorder recorder, ResponseCache cache,
                        RateLimitService rateLimits, PromptService prompts) {
        this.routing = routing;
        this.fallbacks = fallbacks;
        this.meterRegistry = meterRegistry;
        this.properties = properties;
        this.recorder = recorder;
        this.cache = cache;
        this.rateLimits = rateLimits;
        this.prompts = prompts;
    }

    /**
     * Applies the key's rate limits, renders the prompt it names, validates the request, plans its targets and
     * looks it up in the cache; on a miss it also reserves what the call may use on the first target that admits
     * it. A rejected request is logged here and thrown. Response headers are passed to {@code headers}, whether
     * or not it is accepted.
     */
    public ChatExchange prepare(ChatRequest original, ApiKeyPrincipal caller, CacheDirectives directives,
                                BiConsumer<String, String> headers) {
        var call = startCall(original.model(), caller);
        ChatExchange exchange = null;
        try {
            rateLimits.checkRequestRate(caller, headers);
            var resolution = prompts.resolve(original, properties.maxInputChars());
            if (resolution.prompt().isPresent()) {
                var prompt = resolution.prompt().get();
                call = call.using(prompt);
                headers.accept(PROMPT_HEADER, prompt.toString());
            }
            // Limits, routing and the cache see the rendered messages, so moving an alias changes the cache key.
            var request = enforceLimits(resolution.request());
            var targets = routing.plan(request);
            var lookup = cache.lookup(caller, request, directives);
            exchange = new ChatExchange(call, request, targets, lookup, headers);
            // A cached answer costs nothing and reaches no provider, so it needs no reservation.
            if (lookup.hit().isPresent()) {
                exchange.servedFromCache();
            } else {
                fallbacks.admit(exchange);
            }
            return exchange;
        } catch (RuntimeException ex) {
            recorder.failure(exchange == null ? call : exchange.call(), ex, null);
            throw ex;
        }
    }

    public ChatResponse chat(ChatExchange exchange) {
        var cached = exchange.cacheLookup().hit();
        if (cached.isPresent()) {
            recorder.success(exchange.call(), tokensOf(exchange.request(), cached.get()));
            return cached.get();
        }
        try {
            var response = fallbacks.call(exchange, () -> false,
                    (provider, request) -> timed(provider, () -> provider.chat(request)));
            recorder.success(exchange.call(), tokensOf(exchange.request(), response));
            storeInCache(exchange, response);
            return response;
        } catch (RuntimeException ex) {
            recorder.failure(exchange.call(), ex, null);
            throw ex;
        }
    }

    /**
     * Streams chunks to {@code onChunk} and returns the token usage reported in the final chunk
     * (empty if the provider never sent one, e.g. the stream was aborted).
     */
    public Optional<ChatResponse.Usage> stream(ChatExchange exchange, Consumer<ChatChunk> onChunk) {
        var cached = exchange.cacheLookup().hit();
        if (cached.isPresent()) {
            return replay(exchange, cached.get(), onChunk);
        }
        var request = exchange.request();
        var tally = new StreamTally();
        var assembler = cache.assembler(exchange.cacheLookup());
        var outputSent = new AtomicBoolean(false);
        try {
            fallbacks.call(exchange, outputSent::get, (provider, upstream) -> timed(provider, () -> {
                provider.streamChat(upstream, chunk -> {
                    tally.add(chunk);
                    assembler.add(chunk);
                    outputSent.set(true);
                    onChunk.accept(chunk);
                });
                return null;
            }));
            // A completed stream was served even if it produced no chunks, so its prompt still counts.
            recorder.success(exchange.call(),
                    tally.tokens(request).orElseGet(() -> TokenCount.estimate(request, 0)));
            assembler.assemble().ifPresent(response -> storeInCache(exchange, response));
            return tally.reportedUsage();
        } catch (RuntimeException ex) {
            // A stream cut off midway has already consumed tokens.
            recorder.failure(exchange.call(), ex, tally.tokens(request).orElse(null));
            throw ex;
        }
    }

    private Optional<ChatResponse.Usage> replay(ChatExchange exchange, ChatResponse cached,
                                                Consumer<ChatChunk> onChunk) {
        var tokens = tokensOf(exchange.request(), cached);
        try {
            StreamReplay.chunks(cached).forEach(onChunk);
            recorder.success(exchange.call(), tokens);
            return Optional.ofNullable(cached.usage());
        } catch (RuntimeException ex) {
            recorder.failure(exchange.call(), ex, tokens);
            throw ex;
        }
    }

    /** A fallback's answer is not what the client asked for, so it is not cached as the requested model's. */
    private void storeInCache(ChatExchange exchange, ChatResponse response) {
        if (!exchange.call().fallbackUsed()) {
            cache.store(exchange.cacheLookup(), response);
        }
    }

    private RequestRecorder.Call startCall(String model, ApiKeyPrincipal caller) {
        String providerName = routing.providerFor(model).map(ProviderClient::name).orElse(null);
        return new RequestRecorder.Call(caller, model, model, providerName, Instant.now(), false, Reservation.NONE, null);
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
