package com.gateway.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.gateway.metrics.TestMetrics;
import com.gateway.cost.ModelPrice;
import com.gateway.cost.ModelPricingRepository;
import com.gateway.cost.PriceBook;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

class RequestLogWriterTest {

    private final RequestLogRepository repository = mock(RequestLogRepository.class);
    private final ModelPricingRepository pricingRepository = mock(ModelPricingRepository.class);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private RequestLogWriter writerWith(int queueCapacity, int batchSize) {
        when(pricingRepository.loadPriceBook()).thenReturn(new PriceBook(List.of(
                new ModelPrice("fake", "priced", 1_000_000, 2_000_000, Instant.EPOCH))));
        return new RequestLogWriter(repository, pricingRepository,
                new UsageProperties(queueCapacity, batchSize, Duration.ofMillis(10)), meterRegistry,
                TestMetrics.on(meterRegistry));
    }

    private static RequestLog entry(String model) {
        return new RequestLog(Instant.now(), UUID.randomUUID(), model, model, "fake", 5, 200, 1, 2, 3, false, false,
                null, null, null);
    }

    private static RequestLog withTokens(String model, Integer prompt, Integer completion, Integer total) {
        return new RequestLog(Instant.now(), UUID.randomUUID(), model, model, "fake", 5, 200,
                prompt, completion, total, false, false, null, null, null);
    }

    @SuppressWarnings("unchecked")
    private List<Long> writtenCosts(RequestLog... entries) {
        var writer = writerWith(10, 10);
        List.of(entries).forEach(writer::submit);
        writer.flush();
        ArgumentCaptor<List<PricedRequestLog>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).insertAll(rows.capture());
        return rows.getValue().stream().map(PricedRequestLog::notionalCostMicros).toList();
    }

    @Test
    void pricesEntriesAndCostsRequestsWithoutTokensAtZero() {
        assertThat(writtenCosts(withTokens("priced", 10, 5, 15), withTokens("priced", null, null, null)))
                .containsExactly(20L, 0L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void costsACacheHitNothingAndRecordsWhatItSaved() {
        var writer = writerWith(10, 10);
        writer.submit(cacheHit("priced"));
        writer.submit(cacheHit("unlisted"));
        writer.submit(withTokens("priced", 1, 2, 3));
        writer.flush();
        ArgumentCaptor<List<PricedRequestLog>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).insertAll(rows.capture());

        // 10 input at $1 and 5 output at $2 per 1M is 20 micro-dollars.
        assertThat(rows.getValue()).extracting(PricedRequestLog::notionalCostMicros).containsExactly(0L, 0L, 5L);
        assertThat(rows.getValue()).extracting(PricedRequestLog::savedCostMicros).containsExactly(20L, null, 0L);
    }

    private static RequestLog cacheHit(String model) {
        return new RequestLog(Instant.now(), UUID.randomUUID(), model, model, "fake", 1, 200, 10, 5, 15, false, true,
                null, null, null);
    }

    @Test
    void billsReasoningTokensThatOnlyAppearInTheTotal() {
        // 10 input + (40 - 10) output at twice the price.
        assertThat(writtenCosts(withTokens("priced", 10, 5, 40))).containsExactly(70L);
    }

    @Test
    void leavesTheCostUnknownAndCountsItWhenTheModelHasNoPrice() {
        assertThat(writtenCosts(withTokens("unlisted", 10, 5, 15))).containsExactly((Long) null);
        assertThat(meterRegistry.get("gateway.cost.unpriced").counter().count()).isEqualTo(1);
    }

    @Test
    void writesQueuedEntriesInBatchesOfTheConfiguredSize() {
        var batchSizes = new ArrayList<Integer>();
        doAnswer(invocation -> batchSizes.add(invocation.<List<PricedRequestLog>>getArgument(0).size()))
                .when(repository).insertAll(anyList());
        var writer = writerWith(10, 2);
        for (int i = 0; i < 5; i++) {
            writer.submit(entry("m" + i));
        }

        writer.flush();

        assertThat(batchSizes).containsExactly(2, 2, 1);
    }

    @Test
    void doesNothingWhenQueueIsEmpty() {
        writerWith(10, 2).flush();

        verify(repository, never()).insertAll(anyList());
    }

    @Test
    void dropsAndCountsEntriesWhenQueueIsFullInsteadOfBlocking() {
        var writer = writerWith(1, 10);

        writer.submit(entry("kept"));
        writer.submit(entry("dropped"));

        assertThat(meterRegistry.get("gateway.usage.logs.dropped").counter().count()).isEqualTo(1);
    }

    @Test
    void survivesDatabaseFailureAndCountsLostEntries() {
        doThrow(new DataAccessResourceFailureException("db down")).when(repository).insertAll(anyList());
        var writer = writerWith(10, 10);
        writer.submit(entry("a"));
        writer.submit(entry("b"));

        assertThatCode(writer::flush).doesNotThrowAnyException();

        assertThat(meterRegistry.get("gateway.usage.logs.failed").counter().count()).isEqualTo(2);
    }

    @Test
    void truncatesOverlongModelNamesSoTheyCannotFailABatch() {
        assertThat(entry("x".repeat(500)).model()).hasSize(RequestLog.MAX_MODEL_LENGTH);
    }
}
