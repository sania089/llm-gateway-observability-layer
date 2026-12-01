package com.gateway.cost;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;

/** An immutable snapshot of the price table, used to price a batch of requests. */
public record PriceBook(List<ModelPrice> prices) {

    public PriceBook {
        prices = List.copyOf(prices);
    }

    /** Empty when the model had no price at {@code at}. */
    public OptionalLong costMicros(String provider, String model, Instant at,
                                   int promptTokens, int completionTokens) {
        return prices.stream()
                .filter(price -> price.provider().equals(provider) && price.model().equals(model))
                .filter(price -> !price.effectiveFrom().isAfter(at))
                .max(Comparator.comparing(ModelPrice::effectiveFrom))
                .map(price -> OptionalLong.of(CostCalculator.costMicros(price, promptTokens, completionTokens)))
                .orElseGet(OptionalLong::empty);
    }
}
