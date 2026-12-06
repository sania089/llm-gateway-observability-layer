package com.gateway.cache;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.gateway.provider.ProviderHttp;
import com.gateway.provider.compat.ProviderProperties;
import com.gateway.provider.compat.ProvidersProperties;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Turns text into a unit-length vector through an OpenAI-compatible {@code /embeddings} endpoint of a configured
 * provider. It never throws: without a vector the request simply skips the semantic cache.
 */
@Component
public class EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingClient.class);

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record EmbeddingRequest(String model, String input, Integer dimensions) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EmbeddingResponse(List<Item> data) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Item(float[] embedding) {
        }
    }

    private final SemanticCacheProperties settings;
    private final ProviderProperties provider;
    private final RestClient restClient;

    EmbeddingClient(SemanticCacheProperties settings, ProvidersProperties providers) {
        this.settings = settings;
        this.provider = settings.enabled() ? providers.providers().get(settings.provider()) : null;
        this.restClient = provider == null ? null
                : ProviderHttp.restClient(provider.baseUrl(), settings.timeout(), settings.timeout());
        if (settings.enabled() && provider == null) {
            log.warn("Semantic cache is on but provider '{}' is not configured; it will not be used",
                    settings.provider());
        }
    }

    boolean isAvailable() {
        return restClient != null;
    }

    Optional<float[]> embed(String text) {
        if (!isAvailable() || provider.apiKey() == null || provider.apiKey().isBlank()) {
            return Optional.empty();
        }
        try {
            var body = new EmbeddingRequest(settings.model(), text,
                    settings.dimensions() > 0 ? settings.dimensions() : null);
            var response = restClient.post().uri("/embeddings")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + provider.apiKey())
                    .body(body).retrieve().body(EmbeddingResponse.class);
            return Optional.ofNullable(response).map(EmbeddingResponse::data)
                    .filter(data -> !data.isEmpty()).map(data -> data.getFirst().embedding())
                    .filter(vector -> vector != null && vector.length > 0).map(EmbeddingClient::normalized);
        } catch (RuntimeException ex) {
            // Only the type is logged: messages can quote the request text.
            log.warn("Embedding call failed: {}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    static float[] normalized(float[] vector) {
        double sumOfSquares = 0;
        for (float value : vector) {
            sumOfSquares += (double) value * value;
        }
        double length = Math.sqrt(sumOfSquares);
        if (length == 0) {
            return vector;
        }
        var unit = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            unit[i] = (float) (vector[i] / length);
        }
        return unit;
    }
}
