package com.gateway.usage;

/** What one API key has consumed over a period: its notional cost and the tokens sent to providers. */
public record KeySpend(long notionalCostMicros, long totalTokens) {
}
