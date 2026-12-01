package com.gateway.cost;

/** Notional cost in integer micro-dollars: tokens times the reference price per 1M tokens. */
final class CostCalculator {

    private static final long TOKENS_PER_PRICE_UNIT = 1_000_000;

    private CostCalculator() {
    }

    /**
     * Rounds half up once per request, after adding input and output, so the error stays under one micro-dollar.
     * Overflow throws instead of silently producing a wrong amount.
     */
    static long costMicros(ModelPrice price, int promptTokens, int completionTokens) {
        long scaled = Math.addExact(
                Math.multiplyExact(price.inputMicrosPerMillion(), (long) promptTokens),
                Math.multiplyExact(price.outputMicrosPerMillion(), (long) completionTokens));
        return Math.addExact(scaled, TOKENS_PER_PRICE_UNIT / 2) / TOKENS_PER_PRICE_UNIT;
    }
}
