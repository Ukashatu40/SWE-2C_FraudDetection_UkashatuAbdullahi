package com.shieldpay.fraud.featurestore.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.IpEnrichment;
import com.shieldpay.fraud.common.v1.MerchantRef;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.InMemoryWindows;
import com.shieldpay.fraud.featurestore.application.FeatureRepository.Result;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.cluster.SlotHash;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

/** The Redis script against the plain Java definition of every window. */
class RedisFeatureRepositoryTest {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8").withExposedPorts(6379);
    private static final FeatureRegistry REGISTRY = FeatureRegistry.load(Path.of(System.getProperty("repo.root"), "configs/features/windows.yaml"));
    private static RedisClient client;
    private static StatefulRedisConnection<String, String> connection;

    private final RedisFeatureRepository windows = new RedisFeatureRepository(REGISTRY, connection.async(), Duration.ofSeconds(5));

    @BeforeAll
    static void start() {
        REDIS.start();
        client = RedisClient.create("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        client.setOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build());
        connection = client.connect();
    }

    @AfterAll
    static void stop() {
        connection.close();
        client.shutdown();
        REDIS.stop();
    }

    @BeforeEach
    void clean() {
        connection.sync().flushall();
    }

    private static <T> T pick(Random random, List<T> values) {
        return values.get(random.nextInt(values.size()));
    }

    /** Few cards, devices and merchants, so that windows fill up, overlap and reach their caps. */
    private static EnrichedTransaction random(Random random, int i, long at) {
        Timestamp time = Timestamp.newBuilder().setSeconds(at / 1000).setNanos((int) (at % 1000) * 1_000_000).build();
        TransactionCore.Builder core = TransactionCore.newBuilder().setTransactionId("t" + i).setCardNumberHash("c" + random.nextInt(4)).setReceivedAt(time)
                .setChannel(pick(random, List.of(Channel.CHANNEL_POS, Channel.CHANNEL_ATM, Channel.CHANNEL_ECOMMERCE)))
                .setMerchant(MerchantRef.newBuilder().setMerchantId("m" + random.nextInt(6)).setCountry(pick(random, List.of("IN", "TH", "US", "")))
                        .setMcc(pick(random, List.of("5411", "7995", "6051"))).setTerminalId(random.nextBoolean() ? "term" + random.nextInt(3) : ""));
        if (random.nextInt(4) > 0) {
            core.setDeviceFingerprintHash("d" + random.nextInt(3));
        }
        EnrichedTransaction.Builder tx = EnrichedTransaction.newBuilder().setCore(core).setIp(IpEnrichment.newBuilder().setIpHash("ip" + random.nextInt(2)));
        if (random.nextInt(10) > 0) {
            tx.setBaseAmount(Money.newBuilder().setAmountMinor(random.nextBoolean() ? random.nextInt(20_000) : random.nextLong(900_000_000_000L)).setCurrency("INR"));
        }
        return tx.build();
    }

    @Test
    void redisAgreesWithTheDefinitionOnRandomTraffic() {
        for (long seed = 1; seed <= 4; seed++) {
            connection.sync().flushall();
            Random random = new Random(seed);
            InMemoryWindows expected = new InMemoryWindows(REGISTRY);
            List<EnrichedTransaction> sent = new ArrayList<>();
            long clock = 1_797_900_000_000L;
            for (int i = 0; i < 2500; i++) {
                clock += random.nextInt(seed % 2 == 0 ? 2_000 : 120_000);
                // Every tenth call repeats an earlier transaction, every tenth arrives up to ten minutes late.
                int kind = random.nextInt(10);
                EnrichedTransaction tx = kind == 0 && !sent.isEmpty() ? sent.get(Math.max(0, sent.size() - 1 - random.nextInt(50)))
                        : random(random, i, kind == 1 ? clock - random.nextInt(600_000) : clock);
                sent.add(tx);
                boolean record = random.nextInt(10) > 0;
                Result actual = windows.apply(tx, record, REGISTRY.features(), List.of()).join();
                assertThat(actual.unavailable()).isEmpty();
                assertThat(actual.values()).as("seed %d, step %d", seed, i).isEqualTo(expected.apply(tx, record, REGISTRY.features()));
            }
        }
    }

    @Test
    void simultaneousCallsForOneTransactionCountItOnce() {
        EnrichedTransaction tx = random(new Random(1), 1, 1_797_900_000_000L);
        var calls = java.util.stream.IntStream.range(0, 50).mapToObj(i -> windows.apply(tx, true, REGISTRY.features(), List.of())).toList();
        assertThat(calls).allSatisfy(c -> assertThat(c.join().values()).containsEntry("txn_count_10m", 1.0));
    }

    @Test
    void everyKeyExpires() {
        for (int i = 0; i < 50; i++) {
            windows.apply(random(new Random(i), i, 1_797_900_000_000L + i), true, REGISTRY.features(), List.of()).join();
        }
        assertThat(connection.sync().keys("*")).isNotEmpty().allSatisfy(k -> assertThat(connection.sync().pttl(k)).isBetween(1L, Duration.ofHours(24).toMillis()));
    }

    @Test
    void allKeysOfAnEntityAreInOneClusterSlot() {
        Map<String, Set<Integer>> slots = new java.util.HashMap<>();
        for (FeatureRegistry.Stream s : REGISTRY.streams()) {
            slots.computeIfAbsent(s.scope(), x -> new java.util.HashSet<>()).add(SlotHash.getSlot(s.key("some-entity")));
        }
        assertThat(slots).hasSize(5).allSatisfy((scope, used) -> assertThat(used).as(scope).hasSize(1));
        long spread = java.util.stream.IntStream.range(0, 1000).map(i -> SlotHash.getSlot(REGISTRY.stream("card_all").key("card-" + i))).distinct().count();
        assertThat(spread).as("different cards spread over the cluster").isGreaterThan(900);
    }

    @Test
    void batchFeaturesAreTyped() {
        EnrichedTransaction tx = random(new Random(1), 1, 1_797_900_000_000L);
        connection.sync().hset("fs:b:{cardholder:" + tx.getCore().getCardNumberHash() + "}", Map.of("is_new_mcc", "true", "ecom_share_90d", "0.04"));
        Result r = windows.apply(tx, false, List.of(), REGISTRY.batchFeatures()).join();
        assertThat(r.values()).containsOnly(Map.entry("is_new_mcc", true), Map.entry("ecom_share_90d", 0.04));
        assertThat(r.unavailable()).isEmpty();
    }

    @Test
    void aSlowRedisIsReportedAndDoesNotBlock() {
        EnrichedTransaction tx = random(new Random(1), 1, 1_797_900_000_000L);
        RedisFeatureRepository impatient = new RedisFeatureRepository(REGISTRY, connection.async(), Duration.ofMillis(50));
        connection.sync().clientPause(1000);
        long start = System.nanoTime();
        Result r = impatient.apply(tx, true, List.of(REGISTRY.feature("txn_count_10m").orElseThrow()), List.of("is_new_mcc")).join();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(700));
        assertThat(r.unavailable()).isEqualTo(Set.of("txn_count_10m", "is_new_mcc"));
        assertThat(r.values()).isEmpty();
    }
}
