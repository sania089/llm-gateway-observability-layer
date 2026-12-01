package com.gateway.cost;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TokenEstimatorTest {

    @Test
    void estimatesAboutFourCharactersPerTokenRoundingUp() {
        assertThat(TokenEstimator.estimate(0)).isZero();
        assertThat(TokenEstimator.estimate(1)).isEqualTo(1);
        assertThat(TokenEstimator.estimate(8)).isEqualTo(2);
        assertThat(TokenEstimator.estimate(9)).isEqualTo(3);
    }
}
