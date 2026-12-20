package com.shieldpay.fraud.graph.neo4j;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.AddressRef;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import com.shieldpay.fraud.graph.GraphWriter.At;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.NotificationConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** A real Neo4j with the algorithm library, and short ways to write sample events. */
public final class TestGraph implements AutoCloseable {

    public static final Path CONFIGS = Path.of(System.getProperty("repo.root"), "configs");
    public static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final String PASSWORD = "only-for-tests";

    private final GenericContainer<?> container;
    public final Driver driver;

    @SuppressWarnings("resource")
    public TestGraph() {
        try {
            if (new ProcessBuilder(CONFIGS.resolveSibling("samples/platform/neo4j/build.sh").toString()).inheritIO().start().waitFor() != 0) {
                throw new IllegalStateException("the Neo4j image could not be built");
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
        container = new GenericContainer<>("swe2c-neo4j").withExposedPorts(7687).withEnv("NEO4J_AUTH", "neo4j/" + PASSWORD).withEnv("NEO4J_server_memory_heap_max__size", "768m")
                .withEnv("NEO4J_server_memory_pagecache_size", "128m").waitingFor(Wait.forLogMessage(".*Started\\.\\n", 1)).withStartupTimeout(Duration.ofMinutes(3));
        container.start();
        driver = GraphDatabase.driver(uri(), AuthTokens.basic("neo4j", PASSWORD), Config.builder().withNotificationConfig(NotificationConfig.disableAllConfig()).build());
        Neo4jGraph.createSchema(driver, CONFIGS);
    }

    public String uri() {
        return "bolt://" + container.getHost() + ":" + container.getMappedPort(7687);
    }

    public String password() {
        return PASSWORD;
    }

    public void clear() {
        driver.executableQuery("MATCH (n) DETACH DELETE n").execute();
    }

    public long count(String query) {
        return driver.executableQuery(query).execute().records().getFirst().get(0).asLong();
    }

    @Override
    public void close() {
        driver.close();
        container.stop();
    }

    private static Timestamp at(Instant time) {
        return Timestamp.newBuilder().setSeconds(time.getEpochSecond()).setNanos(time.getNano()).build();
    }

    /** {@code n} names the card, its customer and account. Empty strings leave a field out. */
    public static EnrichedTransaction.Builder payment(int n, String merchant, String device, String address, Instant time) {
        EnrichedTransaction.Builder tx = EnrichedTransaction.newBuilder();
        tx.getCoreBuilder().setTransactionId("t-" + n + "-" + time).setCardNumberHash("card-" + n).setChannel(device.isEmpty() ? Channel.CHANNEL_POS : Channel.CHANNEL_ECOMMERCE).setReceivedAt(at(time)).setTransactionTime(at(time))
                .setDeviceFingerprintHash(device).getMerchantBuilder().setMerchantId(merchant).setName("Shop " + merchant).setMcc("5732");
        if (!address.isEmpty()) {
            tx.getCoreBuilder().setShippingAddress(AddressRef.newBuilder().setAddressHash(address));
        }
        tx.getProfileBuilder().setCustomerHash("cust-" + n).setAccountHash("acct-" + n).setCardAgeDays(1000);
        tx.getBaseAmountBuilder().setAmountMinor(100_000).setCurrency("INR");
        return tx;
    }

    public static EnrichedTransaction transfer(String payer, String payee, Instant time) {
        EnrichedTransaction.Builder tx = payment(Math.floorMod(payer.hashCode(), 1000) + 1000, "upi", "", "", time);
        tx.getCoreBuilder().setChannel(Channel.CHANNEL_UPI).getUpiBuilder().setPayerVpaHash(payer).setPayeeVpaHash(payee);
        return tx.build();
    }

    public static CustomerProfileUpdated identity(int n, String phone, String email, String home, Instant time) {
        CustomerProfileUpdated.Builder e = CustomerProfileUpdated.newBuilder().setCustomerHash("cust-" + n);
        e.getHeaderBuilder().setOccurredAt(at(time));
        e.getContactsBuilder().addPhonesBuilder().setPhoneHash(phone);
        e.getContactsBuilder().addEmailsBuilder().setEmailHash(email);
        e.getContactsBuilder().addHomeAddressesBuilder().setAddressHash(home);
        return e.build();
    }

    public static <T> List<At<T>> batch(long firstOffset, List<T> values) {
        List<At<T>> result = new ArrayList<>();
        for (T v : values) {
            result.add(new At<>(firstOffset + result.size(), NOW, v));
        }
        return result;
    }
}
