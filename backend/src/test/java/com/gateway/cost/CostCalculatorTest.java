package com.gateway.cost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class CostCalculatorTest {

    private static ModelPrice price(long inputMicros, long outputMicros) {
        return new ModelPrice("p", "m", inputMicros, outputMicros, Instant.EPOCH);
    }

    @Test
    void addsInputAndOutputAtTheirOwnPrices() {
        // $0.30 and $2.50 per 1M: 1000 input = 300 micros, 500 output = 1250 micros.
        assertThat(CostCalculator.costMicros(price(300_000, 2_500_000), 1_000, 500)).isEqualTo(1_550);
    }

    @Test
    void costsNothingForZeroTokens() {
        assertThat(CostCalculator.costMicros(price(300_000, 2_500_000), 0, 0)).isZero();
    }

    @Test
    void roundsHalfAMicroDollarUp() {
        assertThat(CostCalculator.costMicros(price(500_000, 0), 1, 0)).isEqualTo(1);
        assertThat(CostCalculator.costMicros(price(499_999, 0), 1, 0)).isZero();
    }

    @Test
    void roundsOnceAfterAddingBothSides() {
        // 0.3 + 0.3 micro-dollars rounds to 1; rounding each side first would give 0.
        assertThat(CostCalculator.costMicros(price(300_000, 300_000), 1, 1)).isEqualTo(1);
    }

    @Test
    void handlesTokenCountsThatWouldOverflowAnInt() {
        assertThat(CostCalculator.costMicros(price(1_000_000, 1_000_000), Integer.MAX_VALUE, Integer.MAX_VALUE))
                .isEqualTo(2L * Integer.MAX_VALUE);
    }

    @Test
    void failsLoudlyRatherThanOverflowing() {
        assertThatThrownBy(() -> CostCalculator.costMicros(price(Long.MAX_VALUE, 0), 2, 0))
                .isInstanceOf(ArithmeticException.class);
    }
}
