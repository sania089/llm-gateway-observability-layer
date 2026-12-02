package com.gateway.usage;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of {@code request_logs}. Deliberately has no prompt or completion text. {@code model} and
 * {@code provider} are what served (or last tried) the request, so cost and quota follow them;
 * {@code requestedModel} is what the client asked for. The prompt fields are null when no prompt was used.
 */
public record RequestLog(
        Instant createdAt,
        UUID apiKeyId,
        String requestedModel,
        String model,
        String provider,
        int latencyMs,
        int status,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        boolean tokensEstimated,
        boolean cacheHit,
        String errorCode,
        String promptName,
        Integer promptVersion) {

    /** Matches the column width; the model name is client-supplied, so a long one must not fail a whole batch. */
    static final int MAX_MODEL_LENGTH = 100;

    public RequestLog {
        requestedModel = truncate(requestedModel);
        model = truncate(model);
    }

    public boolean fallbackUsed() {
        return !requestedModel.equals(model);
    }

    private static String truncate(String model) {
        return model.length() > MAX_MODEL_LENGTH ? model.substring(0, MAX_MODEL_LENGTH) : model;
    }
}
