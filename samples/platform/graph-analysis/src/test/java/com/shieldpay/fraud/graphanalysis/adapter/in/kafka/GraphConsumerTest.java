package com.shieldpay.fraud.graphanalysis.adapter.in.kafka;

import static com.shieldpay.fraud.graph.neo4j.TestGraph.NOW;
import static com.shieldpay.fraud.graph.neo4j.TestGraph.payment;
import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.EnrichedTransactionEvent;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphWriter;
import com.shieldpay.fraud.graph.GraphWriter.At;
import com.shieldpay.fraud.graph.neo4j.Neo4jGraph;
import com.shieldpay.fraud.graph.neo4j.TestGraph;
import com.shieldpay.fraud.graphanalysis.adapter.out.metrics.MicrometerGraphObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.kafka.KafkaContainer;

/** The consumer between a real broker and a real graph. */
class GraphConsumerTest {

    private static final String TOPIC = "fraud.transactions.enriched";

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waiting for " + what).isLessThan(end);
            Thread.sleep(100);
        }
    }

    private static String header(ConsumerRecord<String, byte[]> r, String name) {
        return new String(r.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    private static byte[] event(int card) {
        return EnrichedTransactionEvent.newBuilder().setTransaction(payment(card, "m" + card % 3, "dev", "", NOW)).build().toByteArray();
    }

    @Test
    void everyTransactionIsCountedOnceThroughErrorsRestartsAndBadMessages() throws Exception {
        try (TestGraph db = new TestGraph(); KafkaContainer kafka = new KafkaContainer("apache/kafka:3.9.1")) {
            kafka.start();
            String servers = kafka.getBootstrapServers();
            try (Admin admin = Admin.create(Map.of("bootstrap.servers", servers));
                 KafkaProducer<String, byte[]> producer = new KafkaProducer<>(Map.of("bootstrap.servers", servers), new StringSerializer(), new ByteArraySerializer())) {
                admin.createTopics(List.of(new NewTopic(TOPIC, 2, (short) 1), new NewTopic("fraud.dlq.graph-analysis", 1, (short) 1))).all().get();
                for (int i = 0; i < 300; i++) {
                    producer.send(new ProducerRecord<>(TOPIC, "card-" + i % 50, event(i % 50)));
                }
                producer.send(new ProducerRecord<>(TOPIC, "unreadable", new byte[] {1, 2, 3}));
                producer.send(new ProducerRecord<>(TOPIC, "refused", event(666))).get();

                Neo4jGraph graph = new Neo4jGraph(db.driver, GraphPolicy.load(TestGraph.CONFIGS), TestGraph.CONFIGS, Duration.ofSeconds(20));
                SimpleMeterRegistry metrics = new SimpleMeterRegistry();
                AtomicInteger calls = new AtomicInteger();
                GraphConsumer.Sink<EnrichedTransaction> unreliable = new GraphConsumer.Sink<>() {
                    @Override
                    public int write(String source, List<At<EnrichedTransaction>> batch) {
                        int call = calls.incrementAndGet();
                        if (call == 2) {
                            throw new GraphWriter.Unavailable(new IllegalStateException("the database is restarting"));
                        }
                        if (batch.stream().anyMatch(e -> e.value().getCore().getCardNumberHash().equals("card-666"))) {
                            throw new IllegalArgumentException("a value that the database refuses");
                        }
                        int written = graph.transactions(source, batch);
                        if (call == 4) {
                            throw new GraphWriter.Unavailable(new IllegalStateException("the answer of the database was lost")); // written, but the consumer does not know
                        }
                        return written;
                    }
                };
                for (int run = 1; run <= 2; run++) {
                    GraphConsumer<EnrichedTransaction> consumer = new GraphConsumer<>(servers, TOPIC, "group-" + run, 40, Duration.ofMillis(100), producer, v -> EnrichedTransactionEvent.parseFrom(v).getTransaction(), unreliable, graph,
                            new MicrometerGraphObserver(metrics));
                    Thread thread = Thread.ofPlatform().start(consumer);
                    long expected = run == 1 ? 300 : 350;
                    if (run == 2) { // a new group starts at the beginning for Kafka, but not for the graph
                        for (int i = 0; i < 50; i++) {
                            producer.send(new ProducerRecord<>(TOPIC, "card-" + i, event(i)));
                        }
                        producer.flush();
                    }
                    await(expected + " transactions", () -> db.count("MATCH ()-[t:TRANSACTED_WITH]->() RETURN coalesce(sum(t.transactions), 0)") >= expected);
                    consumer.stop();
                    thread.join();
                    assertThat(db.count("MATCH ()-[t:TRANSACTED_WITH]->() RETURN sum(t.transactions)")).isEqualTo(expected);
                }
                try (KafkaConsumer<String, byte[]> letters = new KafkaConsumer<>(Map.of("bootstrap.servers", servers), new StringDeserializer(), new ByteArrayDeserializer())) {
                    TopicPartition dlq = new TopicPartition("fraud.dlq.graph-analysis", 0);
                    letters.assign(List.of(dlq));
                    letters.seekToBeginning(List.of(dlq));
                    var records = letters.poll(Duration.ofSeconds(10)).records(dlq);
                    assertThat(records).allSatisfy(r -> assertThat(header(r, "dlq.original.topic")).isEqualTo(TOPIC)).extracting(r -> r.key() + " " + header(r, "dlq.error.class")).contains("unreadable DESERIALIZATION", "refused UNKNOWN");
                    assertThat(records).extracting(ConsumerRecord::key).as("no good message is lost with the bad one").containsOnly("unreadable", "refused");
                }
                assertThat(metrics.counter("graph_events_rejected_total", "topic", TOPIC).count()).isGreaterThanOrEqualTo(1);
            }
        }
    }
}
