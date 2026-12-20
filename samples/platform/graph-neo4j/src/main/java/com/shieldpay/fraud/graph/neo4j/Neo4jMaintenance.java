package com.shieldpay.fraud.graph.neo4j;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.graph.GraphMaintenance;
import com.shieldpay.fraud.graph.GraphPolicy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Nightly work. The long calculation runs on the replica, and only its small result is written to the primary.
 * Without a replica both drivers point to the same database.
 */
public final class Neo4jMaintenance implements GraphMaintenance {

    private static final SessionConfig SESSION = SessionConfig.builder().withDatabase("neo4j").build();

    private final Driver primary;
    private final Driver replica;
    private final GraphPolicy policy;
    private final CypherFiles cypher;
    private final Map<String, String> lastEventOf = new LinkedHashMap<>(); // edge type -> property
    private List<Map<String, Object>> ranks = List.of(); // of the last calculation, until store() writes them

    public Neo4jMaintenance(Driver primary, Driver replica, GraphPolicy policy, Path configs) {
        this.primary = primary;
        this.replica = replica;
        this.policy = policy;
        this.cypher = new CypherFiles(configs);
        try {
            for (JsonNode edge : new YAMLMapper().readTree(Files.readString(configs.resolve("graph/schema.yaml"))).get("edges")) {
                if (edge.has("last")) {
                    lastEventOf.put(edge.get("type").asString(), edge.get("last").asString());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized Communities communities(Instant now) {
        String graph = "fraud-" + UUID.randomUUID();
        GraphPolicy.Communities c = policy.communities();
        try (Session session = replica.session(SESSION)) {
            try {
                List<Record> projected = session.run(cypher.get("project"), Map.of("graph", graph, "caps", policy.lookup().publicAbove(), "scan", policy.lookup().scan())).list();
                if (projected.isEmpty() || projected.getFirst().get("nodes").asLong(0) == 0) {
                    return new Communities(0, List.of());
                }
                double modularity = session.run(cypher.get("louvain"), Map.of("graph", graph, "concurrency", c.concurrency())).single().get("modularity").asDouble();
                List<Record> groups = session.run(cypher.get("communities"), Map.of("graph", graph, "concurrency", c.concurrency(), "customers", c.customersAtLeast(),
                        "young_since", Rows.time(now).minusDays(policy.lookup().youngAccountDays()))).list();
                List<Long> possible = groups.stream().filter(g -> g.get("young").asInt() > 0 || g.get("confirmed_customers").asInt() > 0).map(g -> g.get("community").asLong()).toList();
                Map<Long, List<String>> members = new HashMap<>();
                if (!possible.isEmpty()) {
                    session.run(cypher.get("community-members"), Map.of("graph", graph, "communities", possible)).forEachRemaining(r -> members.put(r.get("community").asLong(), r.get("members").asList(Value::asString)));
                }
                Communities result = new Communities(modularity, groups.stream().map(g -> community(g, members.getOrDefault(g.get("community").asLong(), List.of()))).toList());
                List<Map<String, Object>> top = new ArrayList<>();
                for (Record r : session.run(cypher.get("centrality"), Map.of("graph", graph, "concurrency", c.concurrency(), "limit", c.centralityTop())).list()) {
                    top.add(Map.of("id", r.get("id").asString(), "rank", top.size() + 1));
                }
                ranks = top;
                return result;
            } finally {
                session.run("CALL gds.graph.drop($graph, false) YIELD graphName", Map.of("graph", graph)).consume();
            }
        }
    }

    private static Community community(Record r, List<String> members) {
        return new Community(r.get("name").asString(), members, r.get("customers").asInt(), r.get("accounts").asInt(), r.get("young").asInt(), r.get("confirmed_customers").asInt(),
                r.get("confirmed").asInt(), r.get("conductance").asDouble(0));
    }

    @Override
    public synchronized void store(List<Rated> communities) {
        List<Map<String, Object>> rows = communities.stream().map(r -> Map.<String, Object>of("id", r.community().name(), "members", r.community().members(), "suspicion", r.suspicion())).toList();
        try (Session session = primary.session(SESSION)) {
            session.executeWriteWithoutResult(tx -> {
                tx.run(cypher.get("communities-clear")).consume();
                tx.run(cypher.get("communities-write"), Map.of("rows", rows)).consume();
                tx.run(cypher.get("centrality-write"), Map.of("rows", ranks)).consume();
            });
        }
    }

    @Override
    public long prune(Instant before, Consumer<List<Edge>> archive) {
        long removed = 0;
        try (Session session = primary.session(SESSION)) {
            for (var edge : lastEventOf.entrySet()) {
                String select = cypher.get("prune-select").replace("{type}", edge.getKey()).replace("{last}", edge.getValue());
                while (true) {
                    List<Edge> batch = session.run(select, Map.of("before", Rows.time(before), "batch", policy.retentionBatch())).list(r -> new Edge(r.get("id").asString(), r.get("from_type").asString(),
                            r.get("from_ref").asString(), r.get("type").asString(), r.get("to_type").asString(), r.get("to_ref").asString(), r.get("properties").asMap()));
                    if (batch.isEmpty()) {
                        break;
                    }
                    archive.accept(batch); // first: a crash now archives a batch twice, but never loses one
                    session.executeWriteWithoutResult(tx -> tx.run(cypher.get("prune-delete"), Map.of("ids", batch.stream().map(Edge::id).toList())).consume());
                    removed += batch.size();
                }
            }
            while (session.executeWrite(tx -> tx.run(cypher.get("prune-nodes"), Map.of("batch", policy.retentionBatch())).single().get("deleted").asLong()) > 0) { }
        }
        return removed;
    }

    @Override
    public int repair(List<EnrichedTransaction> ledger) {
        List<Map<String, Object>> rows = ledger.stream().map(Rows::transaction).toList();
        try (Session session = primary.session(SESSION)) {
            return session.executeWrite(tx -> {
                List<Map<String, Object>> missing = tx.run(cypher.get("reconcile"), Map.of("rows", rows)).list(r -> {
                    Map<String, Object> row = new HashMap<>(rows.get(r.get("i").asInt()));
                    // What is already there was counted before.
                    row.put("payments", r.get("payment").asBoolean() ? 0 : 1);
                    row.put("transfers", r.get("transfer").asBoolean() ? 0 : 1);
                    return row;
                });
                if (!missing.isEmpty()) {
                    tx.run(cypher.get("transactions"), Map.of("rows", missing)).consume();
                }
                return missing.size();
            });
        }
    }
}
