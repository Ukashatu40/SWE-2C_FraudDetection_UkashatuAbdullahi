package com.shieldpay.fraud.graph.neo4j;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import com.shieldpay.fraud.graph.GraphPolicy.Template;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphReader;
import com.shieldpay.fraud.graph.GraphWriter;
import com.shieldpay.fraud.graph.Neighbour.Label;
import com.shieldpay.fraud.graph.Neighbour;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.neo4j.driver.AccessMode;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.Value;
import org.neo4j.driver.exceptions.Neo4jException;
import org.neo4j.driver.exceptions.ServiceUnavailableException;
import org.neo4j.driver.exceptions.SessionExpiredException;
import org.neo4j.driver.exceptions.TransientException;

/**
 * Lookups and updates. Thread-safe.
 *
 * <p>Neo4j plans a query again when the graph has grown, which takes ten times longer than a decision may wait. Lookups
 * therefore always use the stored plan, and {@link #prepare()} renews the plans outside of the decisions.
 */
public final class Neo4jGraph implements GraphReader, GraphWriter {

    private static final SessionConfig READ = SessionConfig.builder().withDefaultAccessMode(AccessMode.READ).withDatabase("neo4j").build();
    private static final String STORED_PLAN = "CYPHER replan=skip\n";
    private static final String NEW_PLAN = "CYPHER replan=force\n";
    /** For reads that no decision waits for. */
    private static final TransactionConfig BACKGROUND = TransactionConfig.builder().withTimeout(Duration.ofSeconds(30)).build();
    private static final SessionConfig WRITE = SessionConfig.builder().withDatabase("neo4j").build();

    private final Driver driver;
    private final GraphPolicy policy;
    private final CypherFiles cypher;
    private final TransactionConfig timeout;
    private final Map<List<Template>, String> templateQueries = new ConcurrentHashMap<>();
    private final String lookup;

    /** {@code readTimeout}: the database stops a read that nobody waits for any more. */
    public Neo4jGraph(Driver driver, GraphPolicy policy, Path configs, Duration readTimeout) {
        this.driver = driver;
        this.policy = policy;
        this.cypher = new CypherFiles(configs);
        this.lookup = onePlan(cypher.get("lookup"));
        this.timeout = TransactionConfig.builder().withTimeout(readTimeout).build();
    }

    /**
     * Waits at start-up until Neo4j answers, up to the given time. A database that is still starting, or a busy node, is
     * no reason to crash; the service stays not ready meanwhile. Requests later get no such patience (2 s to a connection).
     */
    public static void awaitConnection(Driver driver, Duration patience, Consumer<String> onRetry) {
        Instant end = Instant.now().plus(patience);
        while (true) {
            try {
                driver.verifyConnectivity();
                return;
            } catch (Neo4jException e) {
                if (Instant.now().isAfter(end)) {
                    throw e;
                }
                onRetry.accept(e.getMessage());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** Constraints and indexes. Running it again changes nothing. */
    public static void createSchema(Driver driver, Path configs) {
        try (Session session = driver.session(WRITE)) {
            CypherFiles.statements(configs.resolve("graph/schema.cypher")).forEach(s -> session.run(s).consume());
            session.run("CALL db.awaitIndexes(120)").consume();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One round trip. A transaction function would need three, and a decision has no time for its retries. */
    private <T> List<T> read(String query, Map<String, Object> parameters, TransactionConfig limit, Function<Record, T> row) {
        try (Session session = driver.session(READ)) {
            return session.run(query, parameters, limit).list(row);
        }
    }

    /**
     * Neo4j keeps one plan per combination of parameter types, and even of text lengths. Every payment with another
     * missing field would be planned again. As entries of one map the values have no type, so one plan fits all.
     */
    private static String onePlan(String query) {
        return query.replaceAll("\\$(\\w+)", "\\$p.$1");
    }

    private String query(List<Template> templates) {
        return templateQueries.computeIfAbsent(templates, all -> onePlan(all.stream().map(t -> "CALL () {\n" + cypher.get(t.file()) + "\n}\nRETURN template, size").collect(Collectors.joining("\nUNION ALL\n"))));
    }

    private List<Template> possible(Predicate<String> present) {
        return policy.templates().stream().filter(t -> t.needs().stream().allMatch(present)).toList();
    }

    /** Plans every query that a decision can need. Call it before the first decision, and again while the graph grows. Returns their number. */
    public int prepare() {
        List<String> needs = policy.templates().stream().flatMap(t -> t.needs().stream()).distinct().toList();
        Set<String> queries = new LinkedHashSet<>(List.of(lookup));
        for (int set = 1; set < 1 << needs.size(); set++) {
            int chosen = set;
            List<Template> possible = possible(n -> (chosen & 1 << needs.indexOf(n)) != 0);
            if (!possible.isEmpty()) {
                queries.add(query(possible));
            }
        }
        Map<String, Object> nobody = Map.of("p", parameters(EnrichedTransaction.getDefaultInstance()));
        queries.forEach(q -> read(NEW_PLAN + q, nobody, BACKGROUND, r -> r));
        return queries.size();
    }

    @Override
    public List<Neighbour> neighbours(EnrichedTransaction tx) {
        return read(STORED_PLAN + lookup, Map.of("p", parameters(tx)), timeout, Neo4jGraph::neighbour);
    }

    @Override
    public List<Match> templates(EnrichedTransaction tx) {
        Map<String, Object> p = parameters(tx);
        List<Template> possible = possible(n -> p.get(n) != null);
        if (possible.isEmpty()) {
            return List.of();
        }
        return read(STORED_PLAN + query(possible), Map.of("p", p), timeout, r -> new Match(r.get("template").asString(), r.get("size").asInt()));
    }

    @Override
    public Optional<Instant> asOf() {
        return read("MATCH (o:ConsumerOffset) RETURN max(o.event_time) AS at", Map.of(), BACKGROUND, r -> r.get("at")).stream().filter(v -> !v.isNull()).map(v -> v.asZonedDateTime().toInstant()).findFirst();
    }

    private Map<String, Object> parameters(EnrichedTransaction tx) {
        Map<String, Object> p = new HashMap<>(Rows.transaction(tx));
        ZonedDateTime now = (ZonedDateTime) p.get("at");
        p.put("caps", policy.lookup().publicAbove());
        p.put("scan", policy.lookup().scan());
        p.put("growth_since", now.minusDays(policy.lookup().growthDays()));
        p.put("day_since", now.minusDays(1));
        p.put("young_since", now.minusDays(policy.lookup().youngAccountDays()));
        policy.templates().forEach(t -> {
            switch (t.id()) {
                case "GT-02" -> p.put("ring_customers", t.size());
                case "GT-03" -> p.put("mule_payers", t.size());
                case "GT-04" -> p.put("farm_cards", t.size());
                default -> { }
            }
        });
        return p;
    }

    private static Neighbour neighbour(Record r) {
        Label label = r.get("label").isNull() ? Label.NONE : Label.valueOf(r.get("label").asString().toUpperCase(java.util.Locale.ROOT));
        return new Neighbour(r.get("type").asString(), r.get("ref").asString(), r.get("rel").asString(), r.get("now").asBoolean(), r.get("public").asBoolean() && !r.get("rel").asString().equals(Neighbour.SELF), label, r.get("others").asInt(),
                r.get("confirmed_others").asInt(), r.get("compromised_others").asInt(), r.get("new_others").asInt(), r.get("community_id").asString(""), r.get("community_suspicion").asDouble(0), r.get("centrality_rank").asInt(0));
    }

    @Override
    public int transactions(String source, List<At<EnrichedTransaction>> batch) {
        // Merchants in one order: two batches that lock the same ones cannot wait for each other.
        return write(source, batch, (tx, fresh) -> tx.run(cypher.get("transactions"),
                Map.of("rows", fresh.stream().map(e -> Rows.transaction(e.value())).sorted((a, b) -> ((String) a.get("merchant")).compareTo((String) b.get("merchant"))).toList())).consume());
    }

    @Override
    public int identities(String source, List<At<CustomerProfileUpdated>> batch) {
        return write(source, batch, (tx, fresh) -> {
            // Only the newest list of each customer counts.
            Map<String, CustomerProfileUpdated> latest = new HashMap<>();
            fresh.stream().map(At::value).filter(CustomerProfileUpdated::hasContacts).forEach(e -> latest.put(e.getCustomerHash(), e));
            tx.run(cypher.get("identities"), Map.of("rows", latest.values().stream().map(Rows::identity).toList())).consume();
        });
    }

    @Override
    public int labels(String source, List<At<List<Labelled>>> batch) {
        return write(source, batch, (tx, fresh) -> {
            List<Map<String, Object>> rows = new ArrayList<>();
            fresh.forEach(e -> e.value().forEach(l -> rows.add(Map.of("type", l.type(), "ref", l.ref(), "label", l.label().name().toLowerCase(java.util.Locale.ROOT), "at", Rows.time(l.at())))));
            tx.run(cypher.get("labels"), Map.of("rows", rows)).consume();
        });
    }

    @Override
    public long position(String source) {
        return read("MATCH (o:ConsumerOffset {id: $id}) RETURN o.next AS next", Map.of("id", source), BACKGROUND, r -> r.get("next").asLong()).stream().findFirst().orElse(0L);
    }

    private interface Change<T> {
        void apply(TransactionContext tx, List<At<T>> fresh);
    }

    /** The driver repeats the transaction after a deadlock or a change of the leader. */
    private <T> int write(String source, List<At<T>> batch, Change<T> change) {
        if (batch.isEmpty()) {
            return 0;
        }
        try (Session session = driver.session(WRITE)) {
            return session.executeWrite(tx -> {
                Value next = tx.run(cypher.get("offset"), Map.of("id", source)).single().get("next");
                List<At<T>> fresh = batch.stream().filter(e -> e.offset() >= next.asLong()).toList();
                if (!fresh.isEmpty()) {
                    change.apply(tx, fresh);
                    Instant newest = fresh.stream().map(At::eventTime).max(Instant::compareTo).orElseThrow();
                    tx.run(cypher.get("offset-save"), Map.of("id", source, "next", fresh.getLast().offset() + 1, "event_time", Rows.time(newest))).consume();
                }
                return fresh.size();
            });
        } catch (ServiceUnavailableException | SessionExpiredException | TransientException e) {
            throw new Unavailable(e);
        }
    }
}
