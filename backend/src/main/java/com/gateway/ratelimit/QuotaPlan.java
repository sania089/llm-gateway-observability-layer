package com.gateway.ratelimit;

import com.gateway.cost.PriceBook;
import com.gateway.provider.ChatResponse;
import java.time.Instant;
import java.util.List;

/**
 * The counters one request must fit into, with the prices used to size them, so that settling the request
 * later needs no database call and uses the same prices.
 */
record QuotaPlan(List<QuotaCounter> counters, PriceBook prices, String provider, String model, Instant at) {

    QuotaPlan {
        counters = List.copyOf(counters);
    }

    /** What to add to each counter to turn its reserved amount into what was really used. */
    List<Long> corrections(ChatResponse.Usage used, long requests) {
        return counters.stream()
                .map(counter -> actual(counter.type().unit(), used, requests) - counter.amount())
                .toList();
    }

    private long actual(QuotaLimit.Unit unit, ChatResponse.Usage used, long requests) {
        return switch (unit) {
            case REQUESTS -> requests;
            case TOKENS -> used.totalTokens();
            case COST_MICROS -> cost(used);
        };
    }

    // A plan with a cost counter was only made because the model has a price.
    private long cost(ChatResponse.Usage used) {
        if (used.totalTokens() == 0) {
            return 0;
        }
        return prices.costMicros(provider, model, at, used.promptTokens(), PriceBook.billableOutputTokens(
                used.promptTokens(), used.completionTokens(), used.totalTokens())).orElseThrow();
    }
}
