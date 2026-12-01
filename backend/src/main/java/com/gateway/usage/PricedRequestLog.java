package com.gateway.usage;

/**
 * A request log plus what it cost, or on a cache hit what it saved (notionally). Either amount is null when
 * the model has no price.
 */
record PricedRequestLog(RequestLog log, Long notionalCostMicros, Long savedCostMicros) {
}
