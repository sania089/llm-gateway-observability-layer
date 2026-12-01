package com.gateway.usage;

/** A request log plus its notional cost; the cost is null when the model has no price. */
record PricedRequestLog(RequestLog log, Long notionalCostMicros) {
}
