package com.gateway.cost;

/**
 * Fallback for when a provider reports no usage. Uses the common rule of thumb of about four characters
 * per token; it is deliberately rough, and rows that rely on it are flagged {@code tokens_estimated}.
 */
public final class TokenEstimator {

    private static final int CHARS_PER_TOKEN = 4;

    private TokenEstimator() {
    }

    public static int estimate(long characters) {
        return Math.toIntExact((characters + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN);
    }
}
