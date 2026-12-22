package com.shieldpay.fraud.ingestion.adapter.out.postgres;

import com.google.protobuf.MessageLite;
import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.card.CardIdentity;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.EnrichedTransactionEvent;
import com.shieldpay.fraud.events.v1.EventHeader;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.events.v1.TransactionEvent;
import com.shieldpay.fraud.ingestion.application.Ledger;
import com.shieldpay.fraud.ingestion.application.Refused.Reason;
import com.shieldpay.fraud.ingestion.application.Refused;
import com.shieldpay.fraud.ingestion.application.SubmissionObserver;
import com.shieldpay.fraud.observe.TraceContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Payments, card links and outbox in one database, so that one commit covers them all. */
public final class PostgresLedger implements Ledger {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresLedger.class);
    private static final int SEEN_PRECISION_DAYS = 30; // last_seen is only for deletion after 24 months

    private final DataSource database;
    private final SubmissionObserver observer;

    public PostgresLedger(DataSource database, SubmissionObserver observer) {
        this.database = database;
        this.observer = observer;
    }

    private interface Work<T> {
        T in(Connection c) throws SQLException;
    }

    /** Without the record there is no decision: a database that fails or is slow refuses the payment. */
    private <T> T transaction(Work<T> work) {
        try (Connection c = database.getConnection()) {
            try {
                T result = work.in(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            LOG.warn("the ledger is not available: {}", e.toString());
            throw new Refused(Reason.UNAVAILABLE, "the payment could not be stored, repeat with the same channel_reference");
        }
    }

    @Override
    public Accepted accept(Intake intake) {
        return transaction(c -> {
            TransactionCore core = intake.core().toBuilder().setCardNumberHash(cardRef(c, intake.card(), today(intake))).build();
            try (PreparedStatement insert = c.prepareStatement("INSERT INTO payment (transaction_id, client_id, channel_reference, content_hash, card_ref, received_at) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (client_id, channel_reference) DO NOTHING")) {
                insert.setObject(1, UUID.fromString(core.getTransactionId()));
                insert.setString(2, intake.clientId());
                insert.setString(3, core.getChannelReference());
                insert.setString(4, intake.contentHashes().getFirst());
                insert.setString(5, core.getCardNumberHash());
                insert.setObject(6, time(core.getReceivedAt()));
                if (insert.executeUpdate() == 0) {
                    return stored(c, intake, core);
                }
            }
            publish(c, "fraud.transactions.raw", core, TransactionEvent.newBuilder().setHeader(header(core, "transaction_received", core.getReceivedAt())).setCore(core).setIpAddress(intake.ipAddress()).build());
            return new Accepted(core, Optional.empty());
        });
    }

    private static Accepted stored(Connection c, Intake intake, TransactionCore core) throws SQLException {
        try (PreparedStatement select = c.prepareStatement("SELECT transaction_id, content_hash, card_ref, received_at, action, risk_score, decided_at FROM payment WHERE client_id = ? AND channel_reference = ?")) {
            select.setString(1, intake.clientId());
            select.setString(2, core.getChannelReference());
            try (ResultSet r = select.executeQuery()) {
                r.next();
                if (!intake.contentHashes().contains(r.getString(2))) {
                    throw new Refused(Reason.INVALID, "channel_reference was used for another payment");
                }
                Instant received = r.getObject(4, OffsetDateTime.class).toInstant();
                TransactionCore first = core.toBuilder().setTransactionId(r.getString(1)).setCardNumberHash(r.getString(3))
                        .setReceivedAt(Timestamp.newBuilder().setSeconds(received.getEpochSecond()).setNanos(received.getNano())).build();
                return new Accepted(first, decision(r, 5));
            }
        }
    }

    private static Optional<Decision> decision(ResultSet r, int first) throws SQLException {
        String action = r.getString(first);
        return action == null ? Optional.empty() : Optional.of(new Decision(action, r.getInt(first + 1), r.getObject(first + 2, OffsetDateTime.class).toInstant()));
    }

    /** The name of the card, and links for hashes that are new. Most payments only read here. */
    private String cardRef(Connection c, CardIdentity.Candidates card, LocalDate today) throws SQLException {
        Map<String, String> known = new HashMap<>();
        boolean current = true;
        try (PreparedStatement select = c.prepareStatement("SELECT hash, card_ref, last_seen FROM card_link WHERE hash = ANY (?)")) {
            select.setArray(1, c.createArrayOf("text", card.hashes().toArray()));
            try (ResultSet r = select.executeQuery()) {
                while (r.next()) {
                    known.put(r.getString(1), r.getString(2));
                    current &= !r.getObject(3, LocalDate.class).isBefore(today.minusDays(SEEN_PRECISION_DAYS));
                }
            }
        }
        if (CardIdentity.split(known)) {
            observer.splitCard();
        }
        String name = CardIdentity.name(card, known);
        if (known.size() < card.hashes().size() || !current) {
            List<String> inOneOrder = card.hashes().stream().sorted().toList(); // two payments of one card must not wait for each other in a circle
            try (PreparedStatement link = c.prepareStatement("INSERT INTO card_link (hash, card_ref, last_seen) SELECT unnest(?), ?, ? ON CONFLICT (hash) DO UPDATE SET last_seen = EXCLUDED.last_seen")) {
                link.setArray(1, c.createArrayOf("text", inOneOrder.toArray()));
                link.setString(2, name);
                link.setObject(3, today);
                link.executeUpdate();
            }
        }
        return name;
    }

    @Override
    public Decision decide(EnrichedTransaction tx, RiskDecision decision, Function<RiskDecision, Decision> summary) {
        // PostgreSQL keeps microseconds and rounds the rest; a Linux clock gives nanoseconds. Cut the time to what is stored,
        // so the first answer and every replay of the same reference carry the same decided_at.
        Decision given = summary.apply(decision);
        Decision mine = new Decision(given.action(), given.riskScore(), given.decidedAt().truncatedTo(ChronoUnit.MICROS));
        UUID id = UUID.fromString(tx.getCore().getTransactionId());
        return transaction(c -> {
            try (PreparedStatement update = c.prepareStatement("UPDATE payment SET action = ?, risk_score = ?, decided_at = ? WHERE transaction_id = ? AND action IS NULL")) {
                update.setString(1, mine.action());
                update.setInt(2, mine.riskScore());
                update.setObject(3, mine.decidedAt().atOffset(ZoneOffset.UTC));
                update.setObject(4, id);
                if (update.executeUpdate() == 1) {
                    publish(c, "fraud.transactions.enriched", tx.getCore(), EnrichedTransactionEvent.newBuilder().setHeader(header(tx.getCore(), "transaction_enriched", decision.getDecidedAt())).setTransaction(tx).build());
                    return mine;
                }
            }
            try (PreparedStatement select = c.prepareStatement("SELECT action, risk_score, decided_at FROM payment WHERE transaction_id = ?")) {
                select.setObject(1, id);
                try (ResultSet r = select.executeQuery()) {
                    r.next();
                    return decision(r, 1).orElseThrow();
                }
            }
        });
    }

    private static void publish(Connection c, String topic, TransactionCore core, MessageLite event) throws SQLException {
        try (PreparedStatement insert = c.prepareStatement("INSERT INTO outbox (topic, event_key, payload, traceparent) VALUES (?, ?, ?, ?)")) {
            insert.setString(1, topic);
            insert.setString(2, core.getCardNumberHash());
            insert.setBytes(3, event.toByteArray());
            insert.setString(4, TraceContext.traceparent());
            insert.executeUpdate();
        }
    }

    private static EventHeader header(TransactionCore core, String type, Timestamp at) {
        return EventHeader.newBuilder().setEventId(UUID.randomUUID().toString()).setEventType(type).setOccurredAt(at).setProducer("transaction-ingestion").setCorrelationId(core.getTransactionId()).setMarket(core.getMarket())
                .setTraceId(TraceContext.traceId()).build();
    }

    private static OffsetDateTime time(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos()).atOffset(ZoneOffset.UTC);
    }

    private static LocalDate today(Intake intake) {
        return time(intake.core().getReceivedAt()).toLocalDate();
    }
}
