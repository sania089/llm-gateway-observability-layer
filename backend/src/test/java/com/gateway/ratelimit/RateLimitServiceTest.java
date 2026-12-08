package com.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.gateway.metrics.TestMetrics;
import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.cost.ModelPrice;
import com.gateway.cost.ModelPricingRepository;
import com.gateway.cost.PriceBook;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.compat.ProviderProperties;
import com.gateway.provider.compat.ProvidersProperties;
import com.gateway.usage.CostReportRepository;
import com.gateway.usage.KeySpend;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Limits enforced against a real Redis, including under parallel load from two gateway instances. */
@Testcontainers(disabledWithoutDocker = true)
class RateLimitServiceTest {

    private static final int REDIS_PORT = 6379;
    private static final int PARALLEL_REQUESTS = 100;
    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    /** 40 characters are an estimated 10 prompt tokens, so with max_tokens 90 the worst case is 100. */
    private static final ChatRequest REQUEST = new ChatRequest("m",
            List.of(new ChatMessage("user", "x".repeat(40))), null, null, 90, null, null, null, null);
    /** $1 per 1M input and $2 per 1M output tokens: the worst case costs 10 + 180 = 190 micro-dollars. */
    private static final PriceBook PRICES = new PriceBook(List.of(
            new ModelPrice("groq", "m", 1_000_000, 2_000_000, Instant.EPOCH)));
    private static final ChatResponse.Usage NOTHING = new ChatResponse.Usage(0, 0, 0);

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);

    private final CostReportRepository costReports = mock(CostReportRepository.class);
    private final ModelPricingRepository pricing = mock(ModelPricingRepository.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<LettuceConnectionFactory> factories = new ArrayList<>();
    private final Map<String, String> headers = new HashMap<>();
    private StringRedisTemplate redis;
    private RateLimitService service;

    @BeforeEach
    void startWithAnEmptyRedis() {
        var factory = factory(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT));
        redis = new StringRedisTemplate(factory);
        redis.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
        when(pricing.loadPriceBook()).thenReturn(PRICES);
        when(costReports.findSpend(any(), any())).thenReturn(new KeySpend(0, 0));
        service = service(factory, RateLimitProperties.RedisErrorPolicy.REJECT);
    }

    @AfterEach
    void disconnect() {
        factories.forEach(LettuceConnectionFactory::destroy);
    }

    private LettuceConnectionFactory factory(String host, int port) {
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(5)).build());
        factory.afterPropertiesSet();
        factories.add(factory);
        return factory;
    }

    private RateLimitService service(LettuceConnectionFactory factory,
                                     RateLimitProperties.RedisErrorPolicy onRedisError) {
        var provider = new ProviderProperties("http://unused", "", Duration.ofSeconds(1), Duration.ofSeconds(1),
                List.of("m"), null, null, null, null, null, null,
                new ProviderProperties.Quota(10, 0, 1_000, ZoneOffset.UTC));
        var properties = new RateLimitProperties(100, onRedisError);
        var planner = new QuotaPlanner(new ProvidersProperties(Map.of("groq", provider)), properties, pricing, CLOCK);
        return new RateLimitService(new TokenBuckets(factory), planner,
                new QuotaCounterStore(new StringRedisTemplate(factory), CLOCK), costReports, properties, meters,
                TestMetrics.on(meters), CLOCK);
    }

    private static ApiKeyPrincipal caller(ApiKeyLimits limits) {
        return new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, limits);
    }

    private static ApiKeyLimits limits(Integer rpm, Integer tpm, Long dailyMicros, Long monthlyMicros,
                                       Long dailyTokens, Long monthlyTokens, Integer share) {
        return new ApiKeyLimits(rpm, tpm, dailyMicros, monthlyMicros, dailyTokens, monthlyTokens, share);
    }

    private Reservation reserve(ApiKeyPrincipal caller) {
        return service.reserve(caller, "groq", REQUEST, headers::put);
    }

    private int remainingTokens() {
        return Integer.parseInt(headers.get("x-ratelimit-remaining-tokens"));
    }

    private static void assertRejected(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(GatewayException.class, ex -> {
            assertThat(ex.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(ex.code()).isEqualTo(code);
        });
    }

    /** Starts every call at once on its own virtual thread and counts those that were not rejected. */
    private static long countAccepted(Supplier<Runnable> calls) throws InterruptedException {
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<?>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < PARALLEL_REQUESTS; i++) {
                var call = calls.get();
                results.add(executor.submit(() -> {
                    start.await();
                    call.run();
                    return null;
                }));
            }
            start.countDown();
        }
        long accepted = 0;
        for (var result : results) {
            try {
                result.get();
                accepted++;
            } catch (ExecutionException ex) {
                assertThat(ex.getCause()).isInstanceOfSatisfying(GatewayException.class,
                        cause -> assertThat(cause.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
            }
        }
        return accepted;
    }

    /** Alternates between two services with their own connections, like two gateway instances. */
    private Supplier<RateLimitService> twoInstances() {
        var second = service(factory(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT)),
                RateLimitProperties.RedisErrorPolicy.REJECT);
        var turn = new int[1];
        return () -> turn[0]++ % 2 == 0 ? service : second;
    }

    @Test
    void admitsExactlyTheRequestLimitUnderParallelLoad() throws Exception {
        var caller = caller(limits(10, null, null, null, null, null, null));
        var instances = twoInstances();

        long accepted = countAccepted(() -> {
            var instance = instances.get();
            return () -> instance.checkRequestRate(caller, (name, value) -> { });
        });

        assertThat(accepted).isEqualTo(10);
        assertThat(meters.get("gateway.ratelimit.rejections").tag("limit", "requests_per_minute").counter().count())
                .isEqualTo(90);
    }

    @Test
    void admitsExactlyWhatTheTokensPerMinuteLimitHoldsUnderParallelLoad() throws Exception {
        // Room for 7 worst cases of 100 tokens, and under a second of refill is far less than another 100.
        var caller = caller(limits(null, 700, null, null, null, null, null));

        assertThat(countAccepted(() -> () -> reserve(service, caller))).isEqualTo(7);
    }

    @Test
    void admitsExactlyWhatTheBudgetHoldsUnderParallelLoad() throws Exception {
        // Room for 12 worst cases of 190 micro-dollars, with 189 to spare.
        var caller = caller(limits(null, null, 2_469L, null, null, null, null));
        var instances = twoInstances();

        long accepted = countAccepted(() -> {
            var instance = instances.get();
            return () -> reserve(instance, caller);
        });

        assertThat(accepted).isEqualTo(12);
    }

    @Test
    void admitsExactlyTheProviderShareUnderParallelLoad() throws Exception {
        // 50% of the provider's 10 requests a day. The token share (500) allows the same five.
        var caller = caller(limits(null, null, null, null, null, null, 50));

        assertThat(countAccepted(() -> () -> reserve(service, caller))).isEqualTo(5);
    }

    private static void reserve(RateLimitService instance, ApiKeyPrincipal caller) {
        instance.reserve(caller, "groq", REQUEST, (name, value) -> { });
    }

    /** One busy key is the normal case: contention on its bucket must not read as "Redis is down". */
    @Test
    void servesAHotKeyUnderHeavyConcurrencyWithinTheProductionTimeout() throws Exception {
        var production = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT)),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(250)).build());
        production.afterPropertiesSet();
        factories.add(production);
        var instance = service(production, RateLimitProperties.RedisErrorPolicy.REJECT);
        var caller = caller(limits(1_000_000, null, null, null, null, null, null));
        instance.checkRequestRate(caller, (name, value) -> { }); // connects

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = new ArrayList<Future<?>>();
            for (int i = 0; i < 3_000; i++) {
                calls.add(executor.submit(() -> instance.checkRequestRate(caller, (name, value) -> { })));
            }
            for (var call : calls) {
                call.get();
            }
        }
    }

    @Test
    void reportsTheRequestLimitInHeadersAndSuggestsWhenToRetry() {
        var caller = caller(limits(2, null, null, null, null, null, null));

        service.checkRequestRate(caller, headers::put);
        assertThat(headers).containsEntry("x-ratelimit-limit-requests", "2")
                .containsEntry("x-ratelimit-remaining-requests", "1")
                .containsEntry("x-ratelimit-reset-requests", "30s");
        service.checkRequestRate(caller, headers::put);

        assertThatThrownBy(() -> service.checkRequestRate(caller, headers::put))
                .isInstanceOfSatisfying(GatewayException.class, ex -> {
                    assertThat(ex.code()).isEqualTo("rate_limit_exceeded");
                    assertThat(ex.retryAfter()).isBetween(Duration.ofSeconds(25), Duration.ofSeconds(30));
                });
        assertThat(headers).containsEntry("x-ratelimit-remaining-requests", "0");
    }

    @Test
    void doesNothingForAKeyWithoutLimits() {
        var caller = caller(ApiKeyLimits.NONE);

        service.checkRequestRate(caller, headers::put);

        assertThat(reserve(caller)).isSameAs(Reservation.NONE);
        assertThat(headers).isEmpty();
        assertThat(redis.keys("gw:v1:*")).isEmpty();
    }

    @Test
    void givesBackUnusedTokensWhenTheActualUsageIsLower() {
        var caller = caller(limits(null, 150, null, null, null, null, null));

        reserve(caller).settle(new ChatResponse.Usage(10, 10, 20));
        reserve(caller);

        // 150 - 20 used - 100 held for the second request.
        assertThat(remainingTokens()).isBetween(30, 40);
        assertRejected(() -> reserve(caller), "rate_limit_exceeded");
    }

    @Test
    void chargesTheExtraTokensWhenTheActualUsageIsHigher() {
        var caller = caller(limits(null, 1_000, null, null, null, null, null));

        reserve(caller).settle(new ChatResponse.Usage(10, 940, 950));

        assertThatThrownBy(() -> reserve(caller)).isInstanceOf(GatewayException.class);
        // 50 are left, plus whatever has refilled since (about 17 a second).
        assertThat(remainingTokens()).isBetween(50, 90);
    }

    @Test
    void refusesARequestThatCouldNeverFitTheTokenLimit() {
        var caller = caller(limits(null, 99, null, null, null, null, null));

        assertThatThrownBy(() -> reserve(caller))
                .isInstanceOfSatisfying(GatewayException.class, ex -> {
                    assertThat(ex.code()).isEqualTo("request_exceeds_token_limit");
                    assertThat(ex.retryAfter()).isNull();
                });
    }

    @Test
    void settlesABudgetToTheActualCost() {
        var caller = caller(limits(null, null, 380L, null, null, null, null));

        // 10 input and 20 output tokens cost 50, which leaves room for one more worst case of 190.
        reserve(caller).settle(new ChatResponse.Usage(10, 20, 30));
        reserve(caller);

        assertRejected(() -> reserve(caller), "budget_exceeded");
    }

    @Test
    void releasesTheBudgetOfARequestThatProducedNothing() {
        var caller = caller(limits(null, null, null, null, 100L, null, null));

        reserve(caller).settle(NOTHING);

        assertThatCode(() -> reserve(caller)).doesNotThrowAnyException();
    }

    @Test
    void tellsAClientToWaitUntilTheBudgetWindowEnds() {
        var daily = caller(limits(null, null, null, null, 99L, null, null));
        var monthly = caller(limits(null, null, null, null, null, 99L, null));

        assertThatThrownBy(() -> reserve(daily)).isInstanceOfSatisfying(GatewayException.class,
                ex -> assertThat(ex.retryAfter()).isEqualTo(Duration.ofHours(12)));
        assertThatThrownBy(() -> reserve(monthly)).isInstanceOfSatisfying(GatewayException.class,
                ex -> assertThat(ex.retryAfter()).isEqualTo(Duration.ofDays(16).plusHours(12)));
    }

    @Test
    void takesNothingFromAnyLimitWhenOneOfThemIsFull() {
        // The daily budget has room, the monthly token budget does not.
        var caller = caller(limits(null, 100, 1_000L, null, null, 99L, null));

        assertRejected(() -> reserve(caller), "budget_exceeded");

        assertThat(redis.opsForValue().get("gw:v1:budget:" + caller.id() + ":cost:day:2026-12-15")).isEqualTo("0");
        var unlimitedByBudget = new ApiKeyPrincipal(caller.id(), "tester", null,
                limits(null, 100, null, null, null, null, null));
        assertThatCode(() -> reserve(unlimitedByBudget)).doesNotThrowAnyException();
    }

    @Test
    void rebuildsALostBudgetCounterFromTheRequestLog() {
        var caller = caller(limits(null, null, null, null, 1_000L, 5_000L, null));
        when(costReports.findSpend(caller.id(), Instant.parse("2026-12-15T00:00:00Z")))
                .thenReturn(new KeySpend(0, 901));
        when(costReports.findSpend(caller.id(), Instant.parse("2026-12-01T00:00:00Z")))
                .thenReturn(new KeySpend(0, 4_000));

        assertRejected(() -> reserve(caller), "budget_exceeded");
        assertRejected(() -> reserve(caller), "budget_exceeded");

        // Once per window: the second request found the counters.
        verify(costReports, times(2)).findSpend(eq(caller.id()), any());
    }

    @Test
    void refusesAModelWithoutAPriceWhenTheKeyHasACostBudget() {
        when(pricing.loadPriceBook()).thenReturn(new PriceBook(List.of()));

        assertThatThrownBy(() -> reserve(caller(limits(null, null, 1_000L, null, null, null, null))))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("model_not_priced"));
    }

    @Test
    void releasesTheShareOfARequestThatWasNeverSent() {
        // 10% of 10 requests a day is a single request.
        var caller = caller(limits(null, null, null, null, null, null, 10));

        reserve(caller).cancel();
        reserve(caller).settle(NOTHING);

        // The second was sent, so it keeps its request even though it produced nothing.
        assertRejected(() -> reserve(caller), "provider_share_exceeded");
    }

    @Test
    void keepsEachKeysShareSeparate() {
        reserve(caller(limits(null, null, null, null, null, null, 10)));

        assertThatCode(() -> reserve(caller(limits(null, null, null, null, null, null, 10))))
                .doesNotThrowAnyException();
    }

    @Test
    void givesEveryCounterAnExpiry() {
        reserve(caller(limits(5, 500, 1_000L, 1_000L, 1_000L, 1_000L, 50)));

        var keys = redis.keys("gw:v1:*");

        assertThat(keys).hasSize(7);
        assertThat(keys).allSatisfy(key -> assertThat(redis.getExpire(key)).isPositive());
    }

    @Test
    void rejectsWithA503WhenRedisIsUnreachableByDefault() {
        var broken = service(factory("localhost", 1), RateLimitProperties.RedisErrorPolicy.REJECT);
        var caller = caller(limits(1, 500, null, null, null, null, null));

        assertThatThrownBy(() -> broken.checkRequestRate(caller, headers::put))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> reserve(broken, caller))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("rate_limiter_unavailable"));
        assertThat(meters.counter("gateway.ratelimit.errors").count()).isEqualTo(2);
    }

    @Test
    void servesWithoutLimitsWhenRedisIsUnreachableAndThePolicyIsAllow() {
        var broken = service(factory("localhost", 1), RateLimitProperties.RedisErrorPolicy.ALLOW);
        var caller = caller(limits(1, 500, null, null, 1L, null, 10));

        assertThatCode(() -> broken.checkRequestRate(caller, headers::put)).doesNotThrowAnyException();
        assertThat(broken.reserve(caller, "groq", REQUEST, headers::put)).isSameAs(Reservation.NONE);
    }
}
