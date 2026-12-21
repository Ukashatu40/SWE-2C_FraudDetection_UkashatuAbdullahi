package com.shieldpay.fraud.ingestion.adapter.out.kafka;

import com.shieldpay.fraud.observe.TraceContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.context.Scope;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Sends the events of the outbox to Kafka in the order in which they were stored, and deletes what Kafka has confirmed.
 *
 * <p>Every pod runs one, but only the pod with the lock works, because two would mix the order of the events of a card.
 * While Kafka is down the events wait in the database and payments go on. After a crash some events are sent twice with
 * the same event_id, which every consumer has to expect anyway.
 */
public final class OutboxRelay implements SmartLifecycle, Runnable {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 500;
    private static final long LOCK = 0x6F7574626F78L; // "outbox"
    private static final int STATEMENT_TIMEOUT_MS = 1_500; // below the socket timeout of the pool
    private static final long IDLE_MS = 20;
    private static final long STANDBY_MS = 1000;

    private final DataSource database;
    private final Producer<String, byte[]> kafka;
    private final AtomicLong oldestSeconds;
    private Thread thread;
    private volatile boolean running;

    public OutboxRelay(DataSource database, Producer<String, byte[]> kafka, MeterRegistry metrics) {
        this.database = database;
        this.kafka = kafka;
        this.oldestSeconds = metrics.gauge("outbox_oldest_seconds", new AtomicLong());
    }

    @Override
    public void run() {
        while (running) {
            long pause;
            // Polling belongs to no payment: untraced, or it would start a trace every 20 ms. Each event is sent in its payment's trace.
            try (Scope quiet = TraceContext.untraced()) {
                pause = sendBatch();
            } catch (SQLException | ExecutionException e) {
                LOG.warn("events wait in the outbox: {}", e.toString());
                pause = STANDBY_MS;
            } catch (InterruptedException e) {
                return;
            }
            if (pause > 0) {
                try {
                    Thread.sleep(pause);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /** Returns how long to wait before the next batch. */
    private long sendBatch() throws SQLException, ExecutionException, InterruptedException {
        try (Connection c = database.getConnection()) {
            try {
                long pause = sendBatch(c);
                c.commit();
                return pause;
            } catch (SQLException | ExecutionException | InterruptedException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    private long sendBatch(Connection c) throws SQLException, ExecutionException, InterruptedException {
        List<Long> ids = new ArrayList<>();
        List<Future<?>> sent = new ArrayList<>();
        try (Statement s = c.createStatement()) {
            // The limit of the pool is for payments. Here nobody waits, and a batch that is cancelled is sent twice.
            s.execute("SET LOCAL statement_timeout = " + STATEMENT_TIMEOUT_MS);
            try (ResultSet lock = s.executeQuery("SELECT pg_try_advisory_xact_lock(" + LOCK + ")")) {
                lock.next();
                if (!lock.getBoolean(1)) {
                    return STANDBY_MS;
                }
            }
            try (ResultSet r = s.executeQuery("SELECT id, topic, event_key, payload, extract(epoch FROM now() - stored_at)::bigint, traceparent FROM outbox ORDER BY id LIMIT " + BATCH)) {
                oldestSeconds.set(0);
                while (r.next()) {
                    if (ids.isEmpty()) {
                        oldestSeconds.set(r.getLong(5));
                    }
                    ids.add(r.getLong(1));
                    // In the trace of the payment: the span of the producer and the headers of the record continue it.
                    try (Scope trace = TraceContext.resume(r.getString(6))) {
                        sent.add(kafka.send(new ProducerRecord<>(r.getString(2), r.getString(3), r.getBytes(4))));
                    }
                }
            }
        }
        if (ids.isEmpty()) {
            return IDLE_MS;
        }
        kafka.flush();
        for (Future<?> f : sent) {
            f.get();
        }
        try (PreparedStatement delete = c.prepareStatement("DELETE FROM outbox WHERE id = ANY (?)")) {
            delete.setArray(1, c.createArrayOf("bigint", ids.toArray()));
            delete.executeUpdate();
        }
        return ids.size() == BATCH ? 0 : IDLE_MS;
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("outbox-relay").start(this);
    }

    /** Lets the current batch finish. What is left is sent by the next pod. */
    @Override
    public void stop() {
        running = false;
        try {
            thread.join(15_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running && thread != null && thread.isAlive();
    }
}
