package com.gateway.usage;

import com.gateway.cost.ModelPricingRepository;
import com.gateway.cost.PriceBook;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes request logs off the request path: {@link #submit} only does a non-blocking queue offer,
 * and a scheduled flush prices them and writes them to Postgres in batches.
 */
@Component
public class RequestLogWriter {

    private static final Logger log = LoggerFactory.getLogger(RequestLogWriter.class);

    private final BlockingQueue<RequestLog> queue;
    private final RequestLogRepository repository;
    private final ModelPricingRepository pricingRepository;
    private final int batchSize;
    private final Counter droppedCounter;
    private final Counter failedCounter;
    private final Counter unpricedCounter;

    RequestLogWriter(RequestLogRepository repository, ModelPricingRepository pricingRepository,
                     UsageProperties properties, MeterRegistry meterRegistry) {
        this.queue = new ArrayBlockingQueue<>(properties.queueCapacity());
        this.repository = repository;
        this.pricingRepository = pricingRepository;
        this.batchSize = properties.batchSize();
        this.droppedCounter = Counter.builder("gateway.usage.logs.dropped").register(meterRegistry);
        this.failedCounter = Counter.builder("gateway.usage.logs.failed").register(meterRegistry);
        this.unpricedCounter = Counter.builder("gateway.cost.unpriced").register(meterRegistry);
    }

    public void submit(RequestLog entry) {
        if (!queue.offer(entry)) {
            droppedCounter.increment();
        }
    }

    @Scheduled(fixedDelayString = "${gateway.usage.flush-interval}")
    void flush() {
        var batch = new ArrayList<RequestLog>(batchSize);
        while (queue.drainTo(batch, batchSize) > 0) {
            write(batch);
            batch.clear();
        }
    }

    /** Writes whatever is still queued so a graceful shutdown loses nothing. */
    @PreDestroy
    void flushOnShutdown() {
        flush();
    }

    private void write(List<RequestLog> batch) {
        try {
            var priceBook = pricingRepository.loadPriceBook();
            repository.insertAll(batch.stream().map(entry -> price(entry, priceBook)).toList());
        } catch (DataAccessException ex) {
            failedCounter.increment(batch.size());
            log.error("Failed to write {} request logs; they are discarded", batch.size(), ex);
        }
    }

    /** A cache hit costs nothing; the price of its tokens is what the cache saved. */
    private PricedRequestLog price(RequestLog entry, PriceBook priceBook) {
        Long listPrice = listPriceMicros(entry, priceBook);
        return entry.cacheHit()
                ? new PricedRequestLog(entry, 0L, listPrice)
                : new PricedRequestLog(entry, listPrice, 0L);
    }

    /** Null when the model has no price. */
    private Long listPriceMicros(RequestLog entry, PriceBook priceBook) {
        // Without token counts nothing was consumed that we know of, so the request cost nothing.
        if (entry.promptTokens() == null || entry.completionTokens() == null) {
            return 0L;
        }
        var cost = priceBook.costMicros(entry.provider(), entry.model(), entry.createdAt(),
                entry.promptTokens(), billableOutputTokens(entry));
        if (cost.isEmpty()) {
            unpricedCounter.increment();
            log.warn("No price for model '{}' of provider '{}'; add a model_pricing row",
                    entry.model(), entry.provider());
            return null;
        }
        return cost.getAsLong();
    }

    /** Reasoning tokens are billed as output, and some providers include them only in the total. */
    private static int billableOutputTokens(RequestLog entry) {
        int fromTotal = entry.totalTokens() == null ? 0 : entry.totalTokens() - entry.promptTokens();
        return Math.max(entry.completionTokens(), fromTotal);
    }
}
