package com.shieldpay.fraud.graphanalysis.adapter.in.kafka;

import com.google.protobuf.InvalidProtocolBufferException;
import com.shieldpay.fraud.graph.GraphWriter;
import com.shieldpay.fraud.graph.GraphWriter.At;
import com.shieldpay.fraud.graphanalysis.application.GraphObserver;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Feeds one topic into the graph. The position is kept in the graph itself, next to the data, and not in Kafka: after a
 * crash both are from the same moment.
 *
 * <p>Errors follow docs/04-events/dlq-strategy.md: a message that cannot be read or stored goes to the dead letter topic,
 * and the others continue. While the database is down the same batch is tried again, and nothing is skipped.
 */
public final class GraphConsumer<T> implements Runnable {

    /** Reads one message. */
    public interface Decoder<T> {
        T decode(byte[] value) throws InvalidProtocolBufferException;
    }

    /** One of the methods of {@link GraphWriter}. */
    public interface Sink<T> {
        int write(String source, List<At<T>> batch);
    }

    private static final Logger LOG = LoggerFactory.getLogger(GraphConsumer.class);
    private static final String DLQ = "fraud.dlq.graph-analysis";

    private final String topic;
    private final KafkaConsumer<String, byte[]> consumer;
    private final Producer<String, byte[]> deadLetters;
    private final Decoder<T> decoder;
    private final Sink<T> sink;
    private final GraphWriter graph;
    private final GraphObserver observer;
    private final Duration poll;
    private final String group;
    private volatile boolean running = true;
    private int failures; // in a row

    public GraphConsumer(String servers, String topic, String group, int batch, Duration poll, Producer<String, byte[]> deadLetters, Decoder<T> decoder, Sink<T> sink, GraphWriter graph, GraphObserver observer) {
        this.topic = topic;
        this.group = group;
        this.poll = poll;
        this.deadLetters = deadLetters;
        this.decoder = decoder;
        this.sink = sink;
        this.graph = graph;
        this.observer = observer;
        this.consumer = new KafkaConsumer<>(Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, servers, ConsumerConfig.GROUP_ID_CONFIG, group, ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false, ConsumerConfig.MAX_POLL_RECORDS_CONFIG, batch,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new ByteArrayDeserializer());
    }

    @Override
    public void run() {
        try (consumer) {
            consumer.subscribe(List.of(topic), new ConsumerRebalanceListener() {
                @Override
                public void onPartitionsRevoked(Collection<TopicPartition> partitions) {}

                @Override
                public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
                    partitions.forEach(GraphConsumer.this::resume);
                }
            });
            while (running) {
                ConsumerRecords<String, byte[]> records = consumer.poll(poll);
                for (TopicPartition partition : records.partitions()) {
                    apply(partition, records.records(partition));
                }
                if (!records.isEmpty()) {
                    consumer.commitAsync(); // only for tools that show the lag
                }
            }
        } catch (WakeupException e) {
            // stop() was called
        } catch (RuntimeException e) {
            LOG.error("the consumer of {} stopped", topic, e);
            throw e;
        }
    }

    private void resume(TopicPartition partition) {
        long next = graph.position(partition.toString());
        if (next > 0) {
            consumer.seek(partition, next);
        }
    }

    private void apply(TopicPartition partition, List<ConsumerRecord<String, byte[]>> records) {
        List<At<T>> batch = new ArrayList<>();
        for (ConsumerRecord<String, byte[]> r : records) {
            try {
                batch.add(new At<>(r.offset(), Instant.ofEpochMilli(r.timestamp()), decoder.decode(r.value())));
            } catch (InvalidProtocolBufferException e) {
                reject(r, "DESERIALIZATION", e);
            }
        }
        if (batch.isEmpty()) {
            return;
        }
        try {
            int written = store(partition, batch, records);
            failures = 0;
            observer.updated(topic, written, Duration.between(batch.getLast().eventTime(), Instant.now()));
        } catch (GraphWriter.Unavailable e) {
            LOG.warn("the graph is not available, {} offset {} will be repeated: {}", partition, records.getFirst().offset(), e.toString());
            consumer.seek(partition, records.getFirst().offset());
            pause();
        }
    }

    /** Halves a batch that the graph refuses until the bad message is alone. */
    private int store(TopicPartition partition, List<At<T>> batch, List<ConsumerRecord<String, byte[]>> records) {
        try {
            return sink.write(partition.toString(), batch);
        } catch (GraphWriter.Unavailable e) {
            throw e;
        } catch (RuntimeException e) {
            if (batch.size() == 1) {
                reject(records.stream().filter(r -> r.offset() == batch.getFirst().offset()).findFirst().orElseThrow(), "UNKNOWN", e);
                return 0;
            }
            int half = batch.size() / 2;
            return store(partition, batch.subList(0, half), records) + store(partition, batch.subList(half, batch.size()), records);
        }
    }

    /** Random, so that the pods do not come back all at once. */
    private void pause() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(Math.min(5000, 100L << Math.min(failures++, 6))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    private void reject(ConsumerRecord<String, byte[]> r, String errorClass, Exception cause) {
        ProducerRecord<String, byte[]> letter = new ProducerRecord<>(DLQ, null, r.key(), r.value(), r.headers()); // keeps trace_id
        Map.of("dlq.original.topic", r.topic(), "dlq.original.partition", Integer.toString(r.partition()), "dlq.original.offset", Long.toString(r.offset()), "dlq.original.timestamp", Long.toString(r.timestamp()),
                "dlq.consumer.group", group, "dlq.error.class", errorClass, "dlq.error.message", cause.getClass().getSimpleName(), // the text of an exception can contain data
                "dlq.attempts", "1", "dlq.first.failure.ts", Long.toString(System.currentTimeMillis()))
                .forEach((name, value) -> letter.headers().add(name, value.getBytes(StandardCharsets.UTF_8)));
        try {
            deadLetters.send(letter).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException("the dead letter topic does not accept messages", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        observer.rejected(topic);
    }

    /** Safe from another thread. The running batch is finished first. */
    public void stop() {
        running = false;
        consumer.wakeup();
    }
}
