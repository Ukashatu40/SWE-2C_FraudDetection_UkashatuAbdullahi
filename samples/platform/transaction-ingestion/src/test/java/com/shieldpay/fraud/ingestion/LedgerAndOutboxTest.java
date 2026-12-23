package com.shieldpay.fraud.ingestion;

import static com.shieldpay.fraud.ingestion.Payments.ACQUIRER;
import static com.shieldpay.fraud.ingestion.Payments.NOW;
import static com.shieldpay.fraud.ingestion.Payments.PAR;
import static com.shieldpay.fraud.ingestion.Payments.TOKEN;
import static com.shieldpay.fraud.ingestion.Payments.decision;
import static com.shieldpay.fraud.ingestion.Payments.keys;
import static com.shieldpay.fraud.ingestion.Payments.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.DeviceEnrichment;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.IpEnrichment;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import com.shieldpay.fraud.card.Keyring;
import com.shieldpay.fraud.events.v1.EnrichedTransactionEvent;
import com.shieldpay.fraud.events.v1.TransactionEvent;
import com.shieldpay.fraud.ingestion.adapter.out.kafka.OutboxRelay;
import com.shieldpay.fraud.ingestion.adapter.out.metrics.MicrometerSubmissionObserver;
import com.shieldpay.fraud.ingestion.adapter.out.postgres.PostgresLedger;
import com.shieldpay.fraud.ingestion.application.Client;
import com.shieldpay.fraud.ingestion.application.Enrichment;
import com.shieldpay.fraud.ingestion.application.Protection;
import com.shieldpay.fraud.ingestion.application.Refused;
import com.shieldpay.fraud.ingestion.application.Scoring;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction.Answer;
import com.shieldpay.fraud.ingestion.application.Validator;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;

/** The service from the request to Kafka, with a real database and a real broker. Only the lookups and the score are replaced. */
@ExtendWith(OutputCaptureExtension.class)
class LedgerAndOutboxTest {

    private static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:17-alpine").withExposedPorts(5432).withEnv("POSTGRES_PASSWORD", "test")
            .waitingFor(Wait.forLogMessage(".*ready to accept connections.*", 2));
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");
    private static final Enrichment LOOKUPS = new Enrichment() {
        @Override
        public Optional<ProfileSummary> profile(String cardRef) {
            return Optional.of(ProfileSummary.newBuilder().setHomeCountry("IN").build());
        }

        @Override
        public Optional<DeviceEnrichment> device(String fingerprintId, String ipAddress) {
            return Optional.of(DeviceEnrichment.getDefaultInstance());
        }

        @Override
        public Optional<IpEnrichment> location(String ipAddress) {
            return Optional.of(IpEnrichment.newBuilder().setCountry("IN").build());
        }

        @Override
        public Optional<Money> inBaseCurrency(Money amount) {
            return Optional.of(amount);
        }
    };

    private static HikariDataSource database;
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final Map<String, EnrichedTransaction> scored = new ConcurrentHashMap<>();
    private Scoring scoring = tx -> {
        scored.put(tx.getCore().getTransactionId(), tx);
        return Optional.of(decision(tx, DecisionAction.DECISION_ACTION_AUTO_APPROVE, 100));
    };

    @BeforeAll
    static void startContainers() {
        java.util.stream.Stream.of(POSTGRES, KAFKA).parallel().forEach(GenericContainer::start);
        String uri = "jdbc:postgresql://localhost:" + POSTGRES.getMappedPort(5432) + "/postgres";
        Flyway.configure().dataSource(uri, "postgres", "test").load().migrate();
        database = IngestionApplication.pool(uri, "postgres", "test", 20, Duration.ofSeconds(5), new SimpleMeterRegistry());
    }

    @AfterAll
    static void stopContainers() {
        database.close();
        POSTGRES.stop();
        KAFKA.stop();
    }

    @BeforeEach
    void emptyTables() throws SQLException {
        try (var c = database.getConnection(); var s = c.createStatement()) {
            s.execute("TRUNCATE payment, card_link, outbox");
            c.commit();
        }
    }

    private SubmitTransaction service(Keyring cardKeys) {
        var observer = new MicrometerSubmissionObserver(metrics);
        return new SubmitTransaction(new Validator(Set.of("IN")), new Protection(cardKeys, keys(9)), new PostgresLedger(database, observer), LOOKUPS, tx -> scoring.decide(tx), observer,
                Executors.newVirtualThreadPerTaskExecutor(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static List<String> column(String sql) throws SQLException {
        try (var c = database.getConnection(); var s = c.createStatement(); var r = s.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (r.next()) {
                values.add(r.getString(1));
            }
            return values;
        }
    }

    private static String cardOf(Answer a) throws SQLException {
        return column("SELECT card_ref FROM payment WHERE transaction_id = '" + a.transactionId() + "'").getFirst();
    }

    @Test
    void aRepeatedReferenceGetsTheStoredAnswer() throws Exception {
        SubmitTransaction service = service(keys(1));
        Answer first = service.submit(order("r-1").build(), ACQUIRER);
        Answer second = service.submit(order("r-1").build(), ACQUIRER);
        assertThat(second).isEqualTo(new Answer(first.transactionId(), first.decision(), true));
        assertThat(scored).hasSize(1);
        assertThat(column("SELECT topic FROM outbox ORDER BY id")).containsExactly("fraud.transactions.raw", "fraud.transactions.enriched");
        assertThat(service(keys(2, 1)).submit(order("r-1").build(), ACQUIRER).replay()).as("also after a key change").isTrue();
        assertThatThrownBy(() -> service.submit(order("r-1").setAmount(Money.newBuilder().setAmountMinor(1).setCurrency("INR")).build(), ACQUIRER)).isInstanceOf(Refused.class).hasMessageContaining("another payment");
        Client other = new Client("acquirer-2", ACQUIRER.scopes(), ACQUIRER.markets());
        assertThat(service.submit(order("r-1").build(), other).transactionId()).as("references are separate per client").isNotEqualTo(first.transactionId());
    }

    /**
     * What a channel does with UNAVAILABLE: the same request again, as the refusal asks. Many payments at once can find the pool
     * still opening its connections (7 of 20 on a GitHub runner); a payment that waits 250 ms for one is refused by design.
     */
    private static Answer asAChannelDoes(Callable<Answer> call) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                return call.call();
            } catch (Refused e) {
                if (e.reason() != Refused.Reason.UNAVAILABLE || attempt == 10) {
                    throw e;
                }
                Thread.sleep(50L * attempt);
            }
        }
    }

    @Test
    void twentyEqualRequestsAtTheSameTimeAreOnePayment() throws Exception {
        SubmitTransaction service = service(keys(1));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Answer> call = () -> asAChannelDoes(() -> service.submit(order("same").build(), ACQUIRER));
            List<Answer> answers = new ArrayList<>();
            for (var f : pool.invokeAll(java.util.Collections.nCopies(20, call))) {
                answers.add(f.get());
            }
            assertThat(answers).extracting(Answer::transactionId).containsOnly(answers.getFirst().transactionId());
            assertThat(answers).extracting(Answer::decision).containsOnly(answers.getFirst().decision());
        }
        assertThat(column("SELECT count(*) FROM payment")).containsExactly("1");
        assertThat(column("SELECT topic FROM outbox ORDER BY id")).containsExactly("fraud.transactions.raw", "fraud.transactions.enriched");
    }

    @Test
    void manyPaymentsOfOneNewCardAtTheSameTimeGetOneName() throws Exception {
        SubmitTransaction service = service(keys(1, 2));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Answer>> calls = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                String reference = "many-" + i;
                calls.add(() -> asAChannelDoes(() -> service.submit(order(reference).setPaymentAccountReference(PAR).build(), ACQUIRER)));
            }
            for (var f : pool.invokeAll(calls)) {
                f.get();
            }
        }
        assertThat(column("SELECT DISTINCT card_ref FROM payment")).hasSize(1);
        assertThat(column("SELECT hash FROM card_link")).hasSize(4); // reference and number, each with two keys
    }

    @Test
    void aPaymentInterruptedBeforeItsDecisionIsFinishedByTheRepetition() throws Exception {
        SubmitTransaction service = service(keys(1));
        Scoring works = scoring;
        scoring = tx -> Optional.empty();
        assertThatThrownBy(() -> service.submit(order("r-1").build(), ACQUIRER)).isInstanceOf(Refused.class);
        String id = column("SELECT transaction_id FROM payment").getFirst();
        scoring = works;
        Answer answer = service.submit(order("r-1").build(), ACQUIRER);
        assertThat(answer.transactionId()).isEqualTo(id);
        assertThat(answer.replay()).isFalse();
        assertThat(column("SELECT topic FROM outbox ORDER BY id")).containsExactly("fraud.transactions.raw", "fraud.transactions.enriched");
    }

    @Test
    void aCardKeepsItsNameThroughAKeyChangeAndAcrossItsTokens() throws Exception {
        String before = cardOf(service(keys(1)).submit(order("r-1").setPaymentAccountReference(PAR).build(), ACQUIRER));
        assertThat(cardOf(service(keys(2, 1)).submit(order("r-2").setPaymentAccountReference(PAR).build(), ACQUIRER))).isEqualTo(before);
        assertThat(cardOf(service(keys(2)).submit(order("r-3").build(), ACQUIRER))).as("old key destroyed").isEqualTo(before);
        SubmitTransactionRequest token = order("r-4").setNetworkToken(TOKEN).setPaymentAccountReference(PAR).build();
        assertThat(cardOf(service(keys(2)).submit(token, ACQUIRER))).as("a token of the same card").isEqualTo(before);
    }

    /** During a key change pods of three kinds run side by side: before, new version known, new version current. */
    @Test
    void aNewCardGetsOneNameWhileTheKeyIsBeingChanged() throws Exception {
        List<SubmitTransaction> pods = List.of(service(keys(1)), service(keys(1, 2)), service(keys(2, 1)));
        for (int first = 0; first < 2; first++) { // the old pods are gone before the version is switched
            emptyTables();
            String name = cardOf(pods.get(first).submit(order("a-" + first).build(), ACQUIRER));
            assertThat(cardOf(pods.get(first + 1).submit(order("b-" + first).build(), ACQUIRER))).isEqualTo(name);
            emptyTables();
            name = cardOf(pods.get(first + 1).submit(order("c-" + first).build(), ACQUIRER));
            assertThat(cardOf(pods.get(first).submit(order("d-" + first).build(), ACQUIRER))).as("the other way round").isEqualTo(name);
        }
    }

    @Test
    void eventsWaitWhileKafkaIsDownAndArriveInOrder() throws Exception {
        SubmitTransaction service = service(keys(1));
        try (var nowhere = IngestionApplication.kafkaProducer("localhost:1")) {
            OutboxRelay relay = new OutboxRelay(database, nowhere, metrics);
            relay.start();
            service.submit(order("r-1").build(), ACQUIRER);
            Thread.sleep(500);
            assertThat(column("SELECT topic FROM outbox")).hasSize(2);
            relay.stop();
        }
        for (int i = 2; i <= 30; i++) {
            service.submit(order("r-" + i).build(), ACQUIRER);
        }
        List<ConsumerRecord<String, byte[]>> raw = relayAndRead("fraud.transactions.raw", 30);
        List<String> references = new ArrayList<>();
        for (var r : raw) {
            references.add(TransactionEvent.parseFrom(r.value()).getCore().getChannelReference());
        }
        assertThat(references).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 30).mapToObj(i -> "r-" + i).toList());
        assertThat(raw).extracting(ConsumerRecord::key).containsOnly(column("SELECT DISTINCT card_ref FROM payment").getFirst());
        assertThat(column("SELECT id FROM outbox")).isEmpty();
    }

    /** Two relays run, as in production. Only one may send. */
    private List<ConsumerRecord<String, byte[]>> relayAndRead(String topic, int count) throws Exception {
        try (var producer = IngestionApplication.kafkaProducer(KAFKA.getBootstrapServers()); var second = IngestionApplication.kafkaProducer(KAFKA.getBootstrapServers());
             var consumer = new KafkaConsumer<>(new HashMap<String, Object>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(), "group.id", "test-" + System.nanoTime(), "auto.offset.reset", "earliest")), new StringDeserializer(), new ByteArrayDeserializer())) {
            OutboxRelay a = new OutboxRelay(database, producer, new SimpleMeterRegistry());
            OutboxRelay b = new OutboxRelay(database, second, new SimpleMeterRegistry());
            a.start();
            b.start();
            List<ConsumerRecord<String, byte[]>> records = new ArrayList<>();
            Set<String> mine = Set.copyOf(column("SELECT DISTINCT transaction_id::text FROM payment"));
            consumer.subscribe(List.of(topic));
            long end = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (records.size() < count && System.nanoTime() < end) {
                for (var r : consumer.poll(Duration.ofMillis(200))) {
                    String id = topic.endsWith("raw") ? TransactionEvent.parseFrom(r.value()).getCore().getTransactionId() : EnrichedTransactionEvent.parseFrom(r.value()).getTransaction().getCore().getTransactionId();
                    if (mine.contains(id)) { // the topics also hold events of other tests
                        records.add(r);
                    }
                }
            }
            a.stop();
            b.stop();
            assertThat(records).hasSize(count);
            return records;
        }
    }

    /** PCI DSS 3.5.1 and ADR-018 as a test: look for the values of the client in everything the service writes. */
    @Test
    void theCardNumberIsNowhereInTheDatabaseInKafkaOrInTheLog(CapturedOutput log) throws Exception {
        SubmitTransaction service = service(keys(1));
        service.submit(order("r-1").build(), ACQUIRER);
        service.submit(order("r-2").setNetworkToken(TOKEN).build(), ACQUIRER);
        assertThatThrownBy(() -> service.submit(order("r-1").setMarket("DE").build(), ACQUIRER)).isInstanceOf(Refused.class);
        String dump = POSTGRES.execInContainer("pg_dump", "-U", "postgres", "--data-only", "--column-inserts", "postgres").getStdout();
        assertThat(dump).contains("INSERT INTO public.payment");
        StringBuilder everything = new StringBuilder(log.getAll()).append(dump);
        for (String hex : column("SELECT encode(payload, 'hex') FROM outbox")) {
            everything.append(new String(java.util.HexFormat.of().parseHex(hex), StandardCharsets.ISO_8859_1));
        }
        String enriched = "";
        for (var r : relayAndRead("fraud.transactions.enriched", 2)) {
            enriched += new String(r.value(), StandardCharsets.ISO_8859_1);
        }
        assertThat(everything + enriched).doesNotContain(Payments.CARD, TOKEN, "asha.plain", "shop.plain", "Plainstreet", "device-77-plain");
        assertThat(enriched).as("the IP address is only on the raw topic").doesNotContain("203.0.113.77");
        assertThat(dump).as("not in a readable column").doesNotContain("203.0.113.77");
    }
}
