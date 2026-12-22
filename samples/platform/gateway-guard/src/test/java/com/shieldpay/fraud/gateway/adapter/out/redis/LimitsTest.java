package com.shieldpay.fraud.gateway.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.gateway.application.LocalLimiter;
import com.shieldpay.fraud.gateway.application.RateLimiter.Limit;
import com.shieldpay.fraud.gateway.application.RateLimiter.Outcome;
import com.shieldpay.fraud.gateway.application.RateLimiter.Tier;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

/** The shared counters on a real Redis. Time is set by the tests, so that windows do not depend on the speed of the machine. */
class LimitsTest {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8").withExposedPorts(6379);
    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final long START = Instant.parse("2026-12-20T10:00:00Z").toEpochMilli();
    private static RedisClient client;
    private static RedisAsyncCommands<String, byte[]> redis;
    private static RedisCounters counters;

    @BeforeAll
    static void connect() {
        REDIS.start();
        client = RedisClient.create("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        client.setOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build());
        redis = client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE)).async();
        counters = new RedisCounters(redis, Duration.ofSeconds(5));
    }

    @AfterAll
    static void stop() {
        client.shutdown();
        REDIS.stop();
    }

    private static Limit limit(Tier tier, String key, long max, Duration window) {
        return new Limit(tier, key, max, window, false);
    }

    private static Outcome at(long ms, Limit... limits) {
        return counters.acquire(List.of(limits), START + ms).orElseThrow();
    }

    @Test
    void theScriptAndTheJavaCodeDecideTheSame() {
        AtomicLong now = new AtomicLong(START);
        LocalLimiter java = new LocalLimiter(1, clock(now));
        Random random = new Random(11);
        int refused = 0;
        for (int i = 0; i < 4000; i++) {
            now.addAndGet(random.nextInt(60));
            List<Limit> limits = List.of(limit(Tier.CLIENT, "same:c" + random.nextInt(3), 12, SECOND), limit(Tier.ENDPOINT, "same:e", 25, SECOND), limit(Tier.GLOBAL, "same:g", 900, Duration.ofMinutes(1)));
            Outcome shared = counters.acquire(limits, now.get()).orElseThrow();
            assertThat(shared).as("request %d", i).isEqualTo(java.acquire(limits));
            refused += shared.refusedBy().isPresent() ? 1 : 0;
        }
        assertThat(refused).isBetween(200, 3800);
    }

    private static Clock clock(AtomicLong ms) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(ms.get());
            }
        };
    }

    @Test
    void manyPodsTogetherNeverExceedTheLimit() throws Exception {
        Limit l = limit(Tier.CLIENT, "race", 100, Duration.ofMinutes(1));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Boolean>> calls = IntStream.range(0, 2000).<Callable<Boolean>>mapToObj(i -> () -> counters.acquire(List.of(l), START).orElseThrow().refusedBy().isEmpty()).toList();
            long allowed = 0;
            for (var f : pool.invokeAll(calls)) {
                allowed += f.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(100);
        }
    }

    /** With a plain counter per second, 100 requests at the end of one second and 100 at the start of the next would pass. */
    @Test
    void twoWindowsDoNotAddUpToADoubleBurst() {
        Limit l = limit(Tier.CLIENT, "edge", 100, SECOND);
        assertThat(allowed(l, 990, 200)).isEqualTo(100);
        assertThat(allowed(l, 1000, 200)).isZero();
        assertThat(allowed(l, 1500, 200)).isEqualTo(50);
        assertThat(allowed(l, 3000, 200)).as("after a pause").isEqualTo(100);
    }

    /** The known weakness of the method: spread out after a burst, one window length can see nearly twice the limit. */
    @Test
    void theWorstCaseInsideOneWindowLengthIsTwiceTheLimit() {
        Limit l = limit(Tier.CLIENT, "worst", 100, SECOND);
        ArrayDeque<Long> passed = new ArrayDeque<>();
        int most = 0;
        for (long ms = 999; ms < 2500; ms++) {
            for (int i = 0; i < (ms == 999 ? 200 : 3); i++) {
                if (at(ms, l).refusedBy().isEmpty()) {
                    passed.add(ms);
                }
            }
            while (!passed.isEmpty() && passed.getFirst() <= ms - 1000) {
                passed.removeFirst();
            }
            most = Math.max(most, passed.size());
        }
        assertThat(most).isBetween(150, 200);
    }

    private static int allowed(Limit l, long ms, int tries) {
        return (int) IntStream.range(0, tries).filter(i -> at(ms, l).refusedBy().isEmpty()).count();
    }

    @Test
    void aRefusedRequestUsesUpNothing() {
        Limit small = limit(Tier.CLIENT, "greedy", 1, SECOND);
        Limit all = limit(Tier.GLOBAL, "everybody", 10, SECOND);
        for (int i = 0; i < 100; i++) {
            at(0, small, all);
        }
        assertThat(allowed(all, 0, 100)).as("one of ten places is taken").isEqualTo(9);
    }

    @Test
    void waitingAsLongAsToldIsEnough() {
        for (long ms : new long[] {100, 700, 999}) {
            Limit l = limit(Tier.CLIENT, "wait" + ms, 50, SECOND);
            allowed(l, 0, 50);
            Outcome refused = at(ms, l);
            assertThat(refused.refusedBy()).contains(Tier.CLIENT);
            assertThat(at(ms + refused.retryAfterSeconds() * 1000, l).refusedBy()).isEmpty();
        }
    }

    @Test
    void tighteningHalvesTheLimitAndEndsByItself() throws Exception {
        Limit l = new Limit(Tier.CLIENT, "attacked", 100, SECOND, true);
        // 1 s, so that the 200 calls below fit in it also on a slow machine; then the factor ends by itself.
        counters.tighten("attacked", 0.5, Duration.ofSeconds(1));
        assertThat(allowed(l, 0, 200)).isEqualTo(50);
        assertThat(at(0, l).quota().limit()).as("the client sees the smaller limit").isEqualTo(50);
        Thread.sleep(1100);
        assertThat(allowed(l, 5000, 200)).isEqualTo(100);
        counters.tighten("attacked", 0.5, Duration.ofMinutes(1));
        counters.release("attacked");
        assertThat(allowed(l, 10000, 200)).isEqualTo(100);
    }

    @Test
    void keysDisappearAfterTwoWindows() throws Exception {
        at(0, limit(Tier.ADDRESS, "short", 5, Duration.ofMillis(200)));
        assertThat(redis.exists("gw:limit:short").get()).isEqualTo(1);
        Thread.sleep(450);
        assertThat(redis.exists("gw:limit:short").get()).isZero();
    }

    @Test
    void aStoreThatDoesNotAnswerGivesNothing() {
        // A connection whose calls never complete, so the timeout decides. A timeout of 1 ns against a running Redis was a
        // race (on a slow machine the answer could come first), and pausing the container disturbed the next tests.
        CompletableFuture<Object> never = new CompletableFuture<>();
        RedisFuture<?> pending = (RedisFuture<?>) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {RedisFuture.class},
                (proxy, method, args) -> method.getDeclaringClass() == RedisFuture.class ? null : method.invoke(never, args));
        @SuppressWarnings("unchecked")
        RedisAsyncCommands<String, byte[]> silent = (RedisAsyncCommands<String, byte[]>) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {RedisAsyncCommands.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "digest" -> "sha";
                    case "evalsha" -> pending;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var late = new RedisCounters(silent, Duration.ofMillis(100));
        assertThat(late.acquire(List.of(limit(Tier.CLIENT, "late", 5, SECOND)))).isEqualTo(Optional.empty());
    }
}
