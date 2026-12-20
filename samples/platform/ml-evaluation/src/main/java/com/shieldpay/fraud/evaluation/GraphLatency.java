package com.shieldpay.fraud.evaluation;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.AddressRef;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.graph.GraphMaintenance.Communities;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphWriter.At;
import com.shieldpay.fraud.graph.neo4j.Neo4jGraph;
import com.shieldpay.fraud.graph.neo4j.Neo4jMaintenance;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.NotificationConfig;

/**
 * Measures the queries and updates of production on a large graph: lookups alone and during updates, one write per
 * payment (synchronous update) and batches (asynchronous update). Run it with nothing else running.
 *
 * <p>Arguments: configuration directory, Neo4j address, password, number of cards, report file.
 */
public final class GraphLatency {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final Neo4jGraph graph;
    private final Neo4jMaintenance maintenance;
    private final Driver driver;
    private final int cards;
    private final Random random = new Random(42);
    private final AtomicLong payments = new AtomicLong();
    private final StringBuilder rows = new StringBuilder();

    private GraphLatency(Path configs, Driver driver, int cards) {
        GraphPolicy policy = GraphPolicy.load(configs);
        Neo4jGraph.createSchema(driver, configs);
        this.driver = driver;
        this.cards = cards;
        this.graph = new Neo4jGraph(driver, policy, configs, Duration.ofSeconds(20));
        this.maintenance = new Neo4jMaintenance(driver, driver, policy, configs);
    }

    public static void main(String[] args) throws Exception {
        try (Driver driver = GraphDatabase.driver(args[1], AuthTokens.basic("neo4j", args[2]), Config.builder().withNotificationConfig(NotificationConfig.disableAllConfig()).build())) {
            GraphLatency test = new GraphLatency(Path.of(args[0]), driver, Integer.parseInt(args[3]));
            if (args[4].equals("load")) {
                test.loadAll();
                return;
            }
            String report = test.run();
            Files.writeString(Path.of(args[4]), report);
            System.out.println(report);
        }
    }

    private void load(String name, long count, String statement) {
        long begin = System.nanoTime();
        try (var session = driver.session()) {
            session.run("UNWIND range(0, $count - 1) AS i CALL (i) { " + statement + " } IN TRANSACTIONS OF 10000 ROWS", Map.of("count", count, "cards", cards, "now", NOW.atZone(ZoneOffset.UTC))).consume();
        }
        System.err.printf("%s: %,d in %.0f s%n", name, count, (System.nanoTime() - begin) / 1e9);
    }

    /** Households of three share an address and a home network. Every mobile network and locker has very many cards. */
    private void loadAll() {
        load("cards", cards, "CREATE (c:Card {card_hash: 'c' + i, bin: '431940', issuer: 'Bank', product_type: 'CLASSIC', created_at: $now})-[:LINKED_ACCOUNT]->(a:Account {account_id: 'a' + i, type: 'card', status: 'active', opened_at: $now - duration({days: 1000})}), "
                + "(u:Customer {customer_hash: 'u' + i, risk_tier: 'LOW'})-[:LINKED_ACCOUNT]->(a), (u)-[:REGISTERED_EMAIL {registration_date: $now - duration({days: 400})}]->(:Email {email_hash: 'e' + i, domain: 'mail.example', disposable: false}), "
                + "(c)-[:SHARED_DEVICE {first_shared_at: $now - duration({days: 60}), last_shared_at: $now}]->(:Device {device_fingerprint: 'd' + i, os: 'Android', browser: 'Chrome', first_seen: $now})");
        load("households", cards / 3 + 1, "CREATE (:PhysicalAddress {address_hash: 'h' + i, city: 'Pune', state: 'MH', country: 'IN', zip: '411001'}), (:IPAddress {ip_hash: 'i' + i, country: 'IN', city: 'Pune', is_vpn: false, is_proxy: false, is_tor: false}), (:PhoneNumber {phone_hash: 'p' + i, carrier: 'x', country: 'IN'})");
        load("shops and public places", 20_000, "CREATE (:Merchant {merchant_id: 'm' + i, name: 'Shop ' + i, mcc: '5411'}) FOREACH (x IN CASE WHEN i < 20 THEN [1] ELSE [] END | CREATE (:IPAddress {ip_hash: 'mobile' + i}), (:PhysicalAddress {address_hash: 'locker' + i}))");
        load("links of households", cards, "MATCH (c:Card {card_hash: 'c' + i}), (u:Customer {customer_hash: 'u' + i}), (h:PhysicalAddress {address_hash: 'h' + i / 3}), (n:IPAddress {ip_hash: 'i' + i / 3}), (p:PhoneNumber {phone_hash: 'p' + i / 3}) "
                + "CREATE (u)-[:SHARED_ADDRESS {relationship_type: 'home', first_at: $now - duration({days: 400}), last_at: $now}]->(h), (c)-[:USED_IP {first_at: $now - duration({days: 60}), timestamp: $now}]->(n), "
                + "(u)-[:REGISTERED_PHONE {registration_date: $now - duration({days: 400})}]->(p)");
        load("links to mobile networks and lockers", cards, "MATCH (c:Card {card_hash: 'c' + i}), (n:IPAddress {ip_hash: 'mobile' + i % 20}) CREATE (c)-[:USED_IP {first_at: $now - duration({days: 60}), timestamp: $now}]->(n) "
                + "WITH c WHERE i % 10 = 0 MATCH (l:PhysicalAddress {address_hash: 'locker' + (i / 10) % 20}) CREATE (c)-[:SHARED_ADDRESS {relationship_type: 'shipping', first_at: $now - duration({days: 60}), last_at: $now}]->(l)");
        load("links to shops", 3L * cards, "MATCH (c:Card {card_hash: 'c' + i / 3}), (m:Merchant {merchant_id: 'm' + (i * 7919) % 20000}) CREATE (c)-[:TRANSACTED_WITH {first_at: $now, timestamp: $now, amount: 500.0, channel: 'POS', transactions: 1}]->(m)");
    }

    private EnrichedTransaction payment(boolean publicPlaces) {
        int n = random.nextInt(cards);
        Instant at = NOW.plusMillis(payments.incrementAndGet());
        Timestamp time = Timestamp.newBuilder().setSeconds(at.getEpochSecond()).setNanos(at.getNano()).build();
        EnrichedTransaction.Builder tx = EnrichedTransaction.newBuilder();
        tx.getCoreBuilder().setTransactionId("t" + payments.get()).setCardNumberHash("c" + n).setChannel(Channel.CHANNEL_ECOMMERCE).setReceivedAt(time).setDeviceFingerprintHash("d" + n)
                .setShippingAddress(AddressRef.newBuilder().setAddressHash(publicPlaces ? "locker" + n % 20 : "h" + n / 3)).getMerchantBuilder().setMerchantId("m" + random.nextInt(20_000));
        tx.getIpBuilder().setIpHash(publicPlaces ? "mobile" + n % 20 : "i" + n / 3);
        tx.getProfileBuilder().setCustomerHash("u" + n).setAccountHash("a" + n).setCardAgeDays(900);
        tx.getBaseAmountBuilder().setAmountMinor(50_000);
        return tx.build();
    }

    private interface Work {
        void run() throws Exception;
    }

    private void measure(String name, int count, Work work) throws Exception {
        long[] took = new long[count];
        for (int i = 0; i < count; i++) {
            long begin = System.nanoTime();
            work.run();
            took[i] = System.nanoTime() - begin;
        }
        row(name, took);
    }

    private void row(String name, long[] took) {
        Arrays.sort(took);
        rows.append(String.format(Locale.ROOT, "| %s | %,d | %.1f ms | %.1f ms | %.1f ms |%n", name, took.length, took[took.length / 2] / 1e6, took[(int) (took.length * 0.95)] / 1e6, took[(int) (took.length * 0.99)] / 1e6));
        System.err.println(rows.substring(rows.lastIndexOf("| " + name)).strip());
    }

    private String run() throws Exception {
        // The database has just started: read everything once, so that it is in memory as in production.
        driver.executableQuery("MATCH (n) RETURN count(properties(n))").execute();
        driver.executableQuery("MATCH ()-[r]->() RETURN count(properties(r))").execute();
        graph.prepare();
        long nodes = count("MATCH (n) RETURN count(n)");
        long edges = count("MATCH ()-[r]->() RETURN count(r)");
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        for (int i = 0; i < 20_000; i++) {
            lookup(threads, payment(i % 4 == 0));
        }
        measure("Lookup and patterns, own device and home", 5000, () -> lookup(threads, payment(false)));
        measure("Lookup and patterns, mobile network and locker", 5000, () -> lookup(threads, payment(true)));
        AtomicLong offset = new AtomicLong();
        for (int i = 0; i < 2000; i++) {
            graph.transactions("single", List.of(new At<>(offset.getAndIncrement(), NOW, payment(i % 4 == 0))));
        }
        measure("One payment written by itself (synchronous update)", 3000, () -> graph.transactions("single", List.of(new At<>(offset.getAndIncrement(), NOW, payment(payments.get() % 4 == 0)))));

        StringBuilder capacity = new StringBuilder();
        for (int writers : new int[] {1, 4, 8}) {
            capacity.append(String.format(Locale.ROOT, "| One payment per transaction | %d | %,.0f |%n", writers, throughput(writers, 1, 10)));
        }
        for (int writers : new int[] {1, 4}) {
            capacity.append(String.format(Locale.ROOT, "| Batches of 500 | %d | %,.0f |%n", writers, throughput(writers, 500, 20)));
        }

        AtomicBoolean stop = new AtomicBoolean();
        AtomicLong written = new AtomicLong();
        long begin = System.nanoTime();
        Thread writer = Thread.ofPlatform().start(() -> {
            long at = 0;
            while (!stop.get()) {
                graph.transactions("background", batch(at, 500));
                at += 500;
                written.addAndGet(500);
            }
        });
        measure("Lookup and patterns while one writer stores batches", 5000, () -> lookup(threads, payment(payments.get() % 4 == 0)));
        stop.set(true);
        writer.join();
        double rate = written.get() / ((System.nanoTime() - begin) / 1e9);

        String analysis;
        begin = System.nanoTime();
        try {
            Communities found = maintenance.communities(NOW);
            analysis = String.format(Locale.ROOT, "Projection, Louvain, conductance and PageRank took %.0f s (modularity %.3f, %,d communities with three or more customers).", (System.nanoTime() - begin) / 1e9, found.modularity(), found.list().size());
        } catch (RuntimeException e) {
            analysis = "It did not finish on this machine: " + e.getMessage().lines().findFirst().orElse("").replaceAll("Currently.*", "") + " In production it has its own machine, the replica.";
        }
        return String.format(Locale.ROOT, """
                # Graph latency (generated)

                Generated by samples/platform/graph-latency.sh. Do not edit by hand.

                **MEASURED** on one laptop (Intel i9-9880H), with Neo4j in a container, %s of heap and %s of page cache. Queries, updates and the driver are those of graph-analysis. There is no real network. Cards are chosen at random. The database was restarted after loading and read once, so it is in memory.

                The graph has %,d cards, %,d nodes and %,d edges. Households of three share an address, a phone and a home network. Each of 20 mobile networks has %,d cards and each of 20 parcel lockers %,d. Size on disk: STORE_SIZE.

                ## Latency, one caller

                | What | Calls | p50 | p95 | p99 |
                |---|---:|---:|---:|---:|
                %s
                During the last row the writer stored %,.0f payments per second. At most %d people per node are counted, so a mobile network costs no more than a home.

                ## Payments written per second

                | Way | Writers | Payments per second |
                |---|---:|---:|
                %s
                ## Nightly analysis

                %s
                """, System.getenv("GRAPH_HEAP"), System.getenv("GRAPH_PAGES"), cards, nodes, edges, cards / 20, cards / 200, rows, rate, 51, capacity, analysis);
    }

    private List<At<EnrichedTransaction>> batch(long offset, int size) {
        List<At<EnrichedTransaction>> batch = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            batch.add(new At<>(offset + i, NOW, payment(i % 4 == 0)));
        }
        return batch;
    }

    /** Payments per second. Every writer has its own partition. */
    private double throughput(int writers, int size, int seconds) throws Exception {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        long begin = System.nanoTime();
        List<Future<Long>> all = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(writers)) {
            for (int w = 0; w < writers; w++) {
                String source = "p-" + writers + "-" + size + "-" + w;
                all.add(pool.submit(() -> {
                    long at = 0;
                    while (System.nanoTime() < end) {
                        graph.transactions(source, batch(at, size));
                        at += size;
                    }
                    return at;
                }));
            }
            long sum = 0;
            for (Future<Long> f : all) {
                sum += f.get();
            }
            double rate = sum / ((System.nanoTime() - begin) / 1e9);
            System.err.printf("%d writers, batches of %d: %,.0f per second%n", writers, size, rate);
            return rate;
        }
    }

    /** As AnalyseRelationships does it. */
    private void lookup(ExecutorService threads, EnrichedTransaction tx) {
        CompletableFuture<?> patterns = CompletableFuture.supplyAsync(() -> graph.templates(tx), threads);
        graph.neighbours(tx);
        patterns.join();
    }

    private long count(String query) {
        return driver.executableQuery(query).execute().records().getFirst().get(0).asLong();
    }
}
