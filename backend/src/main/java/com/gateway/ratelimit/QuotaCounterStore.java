package com.gateway.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** The Redis side of the day and month counters. Lua scripts make each update atomic across counters. */
@Component
class QuotaCounterStore {

    /** Counters outlive their window a little, so late settlements still find them. */
    private static final Duration EXPIRY_MARGIN = Duration.ofHours(1);

    /** All or nothing: returns the 1-based index of the first counter that would overflow, else 0. */
    private static final RedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            for i, key in ipairs(KEYS) do
              local used = tonumber(redis.call('GET', key) or '0')
              if used + tonumber(ARGV[3 * i - 1]) > tonumber(ARGV[3 * i - 2]) then
                return i
              end
            end
            for i, key in ipairs(KEYS) do
              redis.call('INCRBY', key, ARGV[3 * i - 1])
              redis.call('EXPIRE', key, ARGV[3 * i])
            end
            return 0""", Long.class);

    /** A counter that has expired is left alone: recreating it would leave a key that never expires. */
    private static final RedisScript<Long> ADJUST = new DefaultRedisScript<>("""
            for i, key in ipairs(KEYS) do
              if redis.call('EXISTS', key) == 1 and redis.call('INCRBY', key, ARGV[i]) < 0 then
                redis.call('SET', key, 0, 'KEEPTTL')
              end
            end
            return 0""", Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    @Autowired
    QuotaCounterStore(StringRedisTemplate redis) {
        this(redis, Clock.systemUTC());
    }

    QuotaCounterStore(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** The counters that do not exist yet, read in one round trip. */
    List<QuotaCounter> findMissing(List<QuotaCounter> counters) {
        if (counters.isEmpty()) {
            return List.of();
        }
        var values = call(() -> redis.opsForValue().multiGet(keys(counters)));
        return IntStream.range(0, counters.size())
                .filter(index -> values.get(index) == null)
                .mapToObj(counters::get)
                .toList();
    }

    /** Sets a counter's starting value unless another request got there first. */
    void initialize(QuotaCounter counter, long used) {
        call(() -> redis.opsForValue().setIfAbsent(counter.key(), Long.toString(used), timeToLive(counter)));
    }

    /** Adds every counter's amount, or none of them; returns the first counter without room. */
    Optional<QuotaCounter> reserve(List<QuotaCounter> counters) {
        if (counters.isEmpty()) {
            return Optional.empty();
        }
        var arguments = new ArrayList<String>(counters.size() * 3);
        for (var counter : counters) {
            arguments.add(Long.toString(counter.limit()));
            arguments.add(Long.toString(counter.amount()));
            arguments.add(Long.toString(timeToLive(counter).toSeconds()));
        }
        long full = call(() -> redis.execute(RESERVE, keys(counters), arguments.toArray()));
        return full == 0 ? Optional.empty() : Optional.of(counters.get(Math.toIntExact(full - 1)));
    }

    /** {@code deltas} holds one signed correction per counter, in the same order. */
    void adjust(List<QuotaCounter> counters, List<Long> deltas) {
        if (!counters.isEmpty()) {
            call(() -> redis.execute(ADJUST, keys(counters), deltas.stream().map(String::valueOf).toArray()));
        }
    }

    private Duration timeToLive(QuotaCounter counter) {
        return Duration.between(clock.instant(), counter.resetsAt()).plus(EXPIRY_MARGIN);
    }

    private static List<String> keys(List<QuotaCounter> counters) {
        return counters.stream().map(QuotaCounter::key).toList();
    }

    private static <T> T call(Supplier<T> command) {
        try {
            return command.get();
        } catch (DataAccessException ex) {
            throw new LimiterUnavailableException(ex);
        }
    }
}
