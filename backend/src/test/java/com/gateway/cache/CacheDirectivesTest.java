package com.gateway.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CacheDirectivesTest {

    @Test
    void allowsEverythingWithoutAHeaderOrWithUnrelatedDirectives() {
        assertThat(CacheDirectives.parse(null)).isEqualTo(new CacheDirectives(true, true));
        assertThat(CacheDirectives.parse("max-age=0")).isEqualTo(new CacheDirectives(true, true));
    }

    @Test
    void noCacheSkipsTheLookupButStillStoresTheFreshAnswer() {
        assertThat(CacheDirectives.parse(" No-Cache ")).isEqualTo(new CacheDirectives(false, true));
    }

    @Test
    void noStoreNeitherReadsNorWritesEvenAmongOtherDirectives() {
        assertThat(CacheDirectives.parse("max-age=0, no-store")).isEqualTo(new CacheDirectives(false, false));
    }
}
