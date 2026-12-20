package com.shieldpay.fraud.evaluation;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.InMemoryWindows;
import com.shieldpay.fraud.graph.CommunityRules;
import com.shieldpay.fraud.graph.GraphMaintenance;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphScorer;
import com.shieldpay.fraud.graph.GraphScorer.Findings;
import com.shieldpay.fraud.graph.GraphWriter.At;
import com.shieldpay.fraud.graph.GraphWriter.Labelled;
import com.shieldpay.fraud.graph.Neighbour.Label;
import com.shieldpay.fraud.graph.neo4j.Neo4jGraph;
import com.shieldpay.fraud.graph.neo4j.Neo4jMaintenance;
import com.shieldpay.fraud.rules.Facts;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleEvaluator;
import com.shieldpay.fraud.rules.RuleSet;
import com.shieldpay.fraud.rules.RuleSetFiles;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.simulation.DatasetFile;
import com.shieldpay.fraud.simulation.LabelledTransaction;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.NotificationConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Replays the synthetic month through the graph in the order of receipt and writes what the graph said about each
 * transaction of the calibration and holdout days. DecisionStudy uses that file.
 *
 * <p>Nothing is known early: communities are from the night before, and a label arrives 24 hours after the fraud, and
 * only for fraud that a rule had flagged. The rest would come as a chargeback after the end of the data. The victim
 * gets a new card at the same moment.
 *
 * <p>Arguments: configuration directory, dataset directory, Neo4j address, password, signals file, report file.
 */
public final class GraphReplay {

    private static final Duration LABEL_DELAY = Duration.ofHours(24); // ASSUMED: time until an analyst has decided
    private static final int BLOCK = 200;

    private record Due(Instant at, String oldCard, List<Labelled> labels) {}

    private record Pending(LabelledTransaction item, EnrichedTransaction tx, Instant at, boolean flagged) {}

    /** Counts per fraud pattern, or for genuine transactions. */
    private static final class Row {
        int all;
        int raised;
        final Map<String, Integer> reasons = new TreeMap<>();
    }

    private final Path configs;
    private final GraphPolicy policy;
    private final Driver driver;
    private final Neo4jGraph graph;
    private final Neo4jMaintenance maintenance;
    private final GraphScorer scorer;
    private final CommunityRules communityRules;
    private final Map<String, Row> rows = new TreeMap<>();
    private final Map<Integer, long[]> evidence = new TreeMap<>();
    private final Map<String, Long> lastFraudAt = new HashMap<>();
    private final long[] gaps = new long[6]; // no earlier link, then the limits in GAP_LIMITS, then more
    private static final long[] GAP_LIMITS = {1, 2, 5, 60};
    private final long[] triangles = new long[3]; // genuine deliveries, template as written, our template
    private long offset;
    private int nights;
    private int suspicious;
    private double modularity = 1;

    private GraphReplay(Path configs, String uri, String password) {
        this.configs = configs;
        this.policy = GraphPolicy.load(configs);
        this.driver = GraphDatabase.driver(uri, AuthTokens.basic("neo4j", password), Config.builder().withNotificationConfig(NotificationConfig.disableAllConfig()).build());
        Neo4jGraph.createSchema(driver, configs);
        this.graph = new Neo4jGraph(driver, policy, configs, Duration.ofSeconds(20));
        this.maintenance = new Neo4jMaintenance(driver, driver, policy, configs);
        this.scorer = new GraphScorer(policy);
        this.communityRules = new CommunityRules(policy);
    }

    public static void main(String[] args) throws Exception {
        Path configs = Path.of(args[0]);
        GraphReplay replay = new GraphReplay(configs, args[2], args[3]);
        try (Driver unused = replay.driver; OutputStream out = new BufferedOutputStream(Files.newOutputStream(Path.of(args[4])))) {
            replay.run(Path.of(args[1]), out);
        }
        String report = replay.report();
        Files.createDirectories(Path.of(args[5]).getParent());
        Files.writeString(Path.of(args[5]), report);
        System.out.println(report);
    }

    private void run(Path dataset, OutputStream out) throws Exception {
        List<LabelledTransaction> history = DatasetFile.read(dataset);
        Map<String, String> homes = new HashMap<>();
        List<At<CustomerProfileUpdated>> identities = new ArrayList<>();
        try (InputStream in = new BufferedInputStream(Files.newInputStream(dataset.resolve("identities.bin")))) {
            for (CustomerProfileUpdated e = CustomerProfileUpdated.parseDelimitedFrom(in); e != null; e = CustomerProfileUpdated.parseDelimitedFrom(in)) {
                identities.add(new At<>(identities.size(), Instant.ofEpochSecond(e.getHeader().getOccurredAt().getSeconds()), e));
                homes.put(e.getCustomerHash(), e.getContacts().getHomeAddresses(0).getAddressHash());
            }
        }
        for (int i = 0; i < identities.size(); i += policy.updateBatch()) {
            graph.identities("identities", identities.subList(i, Math.min(identities.size(), i + policy.updateBatch())));
        }
        FeatureRegistry registry = FeatureRegistry.load(configs.resolve("features/windows.yaml"));
        RuleSet rules = RuleSetFiles.load(configs.resolve("rules"), new RuleCompiler(configs.resolve("rules/rule.schema.json"), registry));
        ReferenceData reference = ReferenceData.load(configs.resolve("rules/reference-sample.yaml"));
        RuleEvaluator evaluator = new RuleEvaluator(Long.MAX_VALUE, (rule, result, nanos) -> { });
        InMemoryWindows windows = new InMemoryWindows(registry);
        JsonNode split = new YAMLMapper().readTree(Files.readString(configs.resolve("ml/training.yaml"))).get("split");
        int calibrationFrom = split.at("/calibration/0").asInt();
        int holdoutFrom = split.at("/holdout/0").asInt();
        int holdoutTo = split.at("/holdout/1").asInt();

        Map<String, String> newCard = new HashMap<>();
        Deque<Due> due = new ArrayDeque<>();
        List<Pending> block = new ArrayList<>();
        Set<String> touched = new HashSet<>();
        long first = history.getFirst().transaction().getCore().getReceivedAt().getSeconds();
        long day = 0;
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            for (LabelledTransaction item : history) {
                Instant at = Instant.ofEpochSecond(item.transaction().getCore().getReceivedAt().getSeconds(), item.transaction().getCore().getReceivedAt().getNanos());
                long today = (at.getEpochSecond() - first) / 86_400;
                Map<String, Object> features = windows.apply(item.transaction(), true, registry.features());
                features.putAll(item.batchFeatures());
                boolean flagged = item.fraud() && evaluator.evaluate(rules.active(), new Facts(item.transaction(), features, Set.of(), reference), false).score() > 0;

                boolean labelDue = !due.isEmpty() && !due.peek().at().isAfter(at);
                if (today != day || labelDue) {
                    flush(block, touched, day, calibrationFrom, holdoutFrom, holdoutTo, threads, out);
                }
                if (today != day) {
                    day = today;
                    if (day >= calibrationFrom && day <= holdoutTo) {
                        night(at);
                    }
                }
                List<Labelled> labels = new ArrayList<>();
                while (!due.isEmpty() && !due.peek().at().isAfter(at)) {
                    Due d = due.poll();
                    labels.addAll(d.labels());
                    newCard.merge(d.oldCard(), "-2", (a, b) -> a);
                }
                if (!labels.isEmpty()) {
                    graph.labels("labels-" + at + offset, List.of(new At<>(0, at, labels)));
                }
                EnrichedTransaction tx = item.transaction();
                String card = tx.getCore().getCardNumberHash();
                if (newCard.containsKey(card)) {
                    tx = tx.toBuilder().setCore(tx.getCore().toBuilder().setCardNumberHash(card + newCard.get(card))).build();
                }
                if (flagged) {
                    due.add(new Due(at.plus(LABEL_DELAY), card, labels(item, tx, homes, at)));
                }
                // Two transactions that share something are never in one block, so each one sees everything before it.
                // Without lookups (the first days) the order inside a block does not matter.
                List<String> entities = entities(tx);
                if (block.size() >= BLOCK || day >= calibrationFrom && entities.stream().anyMatch(touched::contains)) {
                    flush(block, touched, day, calibrationFrom, holdoutFrom, holdoutTo, threads, out);
                }
                block.add(new Pending(item, tx, at, flagged));
                touched.addAll(entities);
                if (item.fraud() && day >= holdoutFrom && day <= holdoutTo) {
                    gap(entities, at.toEpochMilli());
                }
                if (item.fraud()) {
                    long now = at.toEpochMilli();
                    entities.stream().skip(1).forEach(e -> lastFraudAt.put(e, now));
                }
            }
            flush(block, touched, day, calibrationFrom, holdoutFrom, holdoutTo, threads, out);
        }
    }

    /** Device, IP address and delivery address connect a card with others. Public places are included: both are in one block at most once. */
    private static List<String> entities(EnrichedTransaction tx) {
        TransactionCore c = tx.getCore();
        List<String> all = new ArrayList<>(List.of(c.getCardNumberHash()));
        for (String s : List.of(c.getDeviceFingerprintHash(), tx.getIp().getIpHash(), c.getShippingAddress().getAddressHash())) {
            if (!s.isEmpty()) {
                all.add(s);
            }
        }
        return all;
    }

    private void gap(List<String> entities, long now) {
        long latest = entities.stream().skip(1).mapToLong(e -> lastFraudAt.getOrDefault(e, Long.MIN_VALUE)).max().orElse(Long.MIN_VALUE);
        if (latest == Long.MIN_VALUE) {
            gaps[0]++;
            return;
        }
        int i = 0;
        while (i < GAP_LIMITS.length && now - latest > GAP_LIMITS[i] * 1000) {
            i++;
        }
        gaps[i + 1]++;
    }

    /** What the analyst finds: the device of the thief, the address for the goods, or an invented customer. */
    private static List<Labelled> labels(LabelledTransaction item, EnrichedTransaction tx, Map<String, String> homes, Instant at) {
        TransactionCore c = tx.getCore();
        boolean invented = item.pattern().equals("synthetic_identity");
        List<Labelled> labels = new ArrayList<>();
        labels.add(new Labelled("Card", c.getCardNumberHash(), invented ? Label.CONFIRMED : Label.COMPROMISED, at));
        if (invented) {
            labels.add(new Labelled("Customer", tx.getProfile().getCustomerHash(), Label.CONFIRMED, at));
        }
        if (tx.getDevice().getIsNewDevice()) {
            labels.add(new Labelled("Device", c.getDeviceFingerprintHash(), Label.CONFIRMED, at));
        }
        String address = c.getShippingAddress().getAddressHash();
        if (!address.isEmpty() && !address.equals(homes.get(tx.getProfile().getCustomerHash()))) {
            labels.add(new Labelled("PhysicalAddress", address, Label.CONFIRMED, at));
        }
        return labels;
    }

    private void night(Instant now) {
        graph.prepare(); // the graph has grown since the last night
        GraphMaintenance.Communities found = maintenance.communities(now);
        var rated = communityRules.rate(found);
        rated.ifPresent(maintenance::store);
        modularity = Math.min(modularity, found.modularity());
        suspicious = (int) rated.stream().flatMap(List::stream).filter(r -> communityRules.suspicious(r.suspicion())).count();
        nights++;
        System.err.println("night " + nights + ": " + found.list().size() + " communities, " + suspicious + " suspicious");
    }

    private void flush(List<Pending> block, Set<String> touched, long day, int calibrationFrom, int holdoutFrom, int holdoutTo, ExecutorService threads, OutputStream out) throws Exception {
        if (day >= calibrationFrom && day <= holdoutTo) {
            List<Future<Findings>> answers = new ArrayList<>();
            for (Pending p : block) {
                answers.add(threads.submit(() -> scorer.score(graph.neighbours(p.tx()), graph.templates(p.tx()))));
            }
            for (int i = 0; i < block.size(); i++) {
                Pending p = block.get(i);
                Findings f = answers.get(i).get();
                AnalyseRelationshipsResponse.Builder r = AnalyseRelationshipsResponse.newBuilder().setGraphScore(f.score()).setCommunityId(f.communityId()).setCommunitySuspicionScore(f.communitySuspicion()).setCentralityRank(f.centralityRank())
                        .setNewConnections7D(f.newConnections()).addAllTopologyMatches(f.matches()).addAllRelationships(f.relationships()).setCardUsedByFraudsterBefore(f.usedByFraudsterBefore());
                f.hopsToFraud().ifPresent(r::setHopsToKnownFraud);
                write(out, p.item().transaction().getCore().getTransactionId(), r.build());
                if (day < holdoutFrom) {
                    evidence.computeIfAbsent(f.score() == 0 ? 0 : 1 + (f.score() - 1) / 200, k -> new long[2])[p.item().fraud() ? 1 : 0]++;
                } else {
                    count(p, f);
                }
            }
        }
        List<At<EnrichedTransaction>> batch = new ArrayList<>();
        for (Pending p : block) {
            batch.add(new At<>(offset++, p.at(), p.tx()));
        }
        graph.transactions("replay", batch);
        block.clear();
        touched.clear();
    }

    private static void write(OutputStream out, String id, AnalyseRelationshipsResponse response) throws IOException {
        EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId(id)).build().writeDelimitedTo(out);
        response.writeDelimitedTo(out);
    }

    private void count(Pending p, Findings f) {
        Row row = rows.computeIfAbsent(p.item().fraud() ? p.item().pattern().replace('_', ' ') : "(genuine)", k -> new Row());
        row.all++;
        row.raised += f.score() >= 200 ? 1 : 0;
        if (f.usedByFraudsterBefore()) {
            row.reasons.merge("used before", 1, Integer::sum);
        }
        if (f.hopsToFraud().isPresent()) {
            row.reasons.merge("hops " + f.hopsToFraud().getAsInt(), 1, Integer::sum);
        }
        if (f.communitySuspicion() > 0) {
            row.reasons.merge("community", 1, Integer::sum);
        }
        f.matches().forEach(m -> row.reasons.merge(m.getTemplateId(), 1, Integer::sum));
        if (f.newConnections() > policy.lookup().growthMoreThan()) {
            row.reasons.merge("growth", 1, Integer::sum);
        }
        TransactionCore c = p.tx().getCore();
        if (!p.item().fraud() && c.hasShippingAddress()) {
            triangles[0]++;
            triangles[1] += triangleAsWritten(c) ? 1 : 0;
            triangles[2] += f.matches().stream().anyMatch(m -> m.getTemplateId().equals("GT-01")) ? 1 : 0;
        }
    }

    /** The example of p.12, word for word. */
    private boolean triangleAsWritten(TransactionCore c) {
        return !driver.executableQuery("""
                MATCH (x:PhysicalAddress {address_hash: $address})<-[:SHARED_ADDRESS {relationship_type: 'shipping'}]-(b:Card)-[:SHARED_DEVICE]->(:Device {device_fingerprint: $device})
                WHERE b.card_hash <> $card AND EXISTS { (b)-[:TRANSACTED_WITH]->(n:Merchant)-[:SHARED_ADDRESS {relationship_type: 'ships_to'}]->(x) WHERE n.merchant_id <> $merchant }
                RETURN 1 LIMIT 1""").withParameters(Map.of("address", c.getShippingAddress().getAddressHash(), "device", c.getDeviceFingerprintHash(), "card", c.getCardNumberHash(), "merchant", c.getMerchant().getMerchantId()))
                .execute().records().isEmpty();
    }

    private String report() throws Exception {
        StringBuilder s = new StringBuilder("# Graph study (generated)\n\nGenerated by samples/platform/graph-study.sh from synthetic data. Do not edit by hand.\n\n");
        Row genuine = rows.get("(genuine)");
        int fraud = rows.entrySet().stream().filter(e -> !e.getKey().equals("(genuine)")).mapToInt(e -> e.getValue().all).sum();
        s.append(String.format(Locale.ROOT, """
                **SIMULATED.** The month runs through Neo4j in the order of receipt, with the queries of production. Counted are the holdout days: %,d genuine and %,d fraudulent transactions. Policy %s, configuration fingerprint `%s`.

                **The data decides these figures.** The generator gives rings common addresses and phones, because p.11 says that rings have them. That the graph finds such rings shows that the queries work. It does not show how many real rings behave like this.

                A label arrives 24 hours after the fraud and only when a rule had flagged it. Communities are from the night before. Victims get a new card.

                ## What the graph raises

                Share of transactions with a graph score of 200 or more. The other columns count transactions per finding.

                | Pattern | Transactions | Raised | 1 step from fraud | 2 steps | Community | GT-01 | GT-02 | GT-04 | Growth | Card used by a fraudster before |
                |---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
                """, genuine.all, fraud, policy.version(), Fingerprints.graph(configs)));
        rows.forEach((name, r) -> s.append(String.format(Locale.ROOT, "| %s | %,d | %s | %d | %d | %d | %d | %d | %d | %d | %d |%n", name, r.all, String.format(Locale.ROOT, name.startsWith("(") ? "%.2f%%" : "%.1f%%", 100.0 * r.raised / r.all),
                n(r, "hops 1"), n(r, "hops 0") + n(r, "hops 2"), n(r, "community"), n(r, "GT-01"), n(r, "GT-02"), n(r, "GT-04"), n(r, "growth"), n(r, "used before"))));
        s.append(String.format(Locale.ROOT, """

                The last column is not part of the score. There the owner pays, after a thief had used the card unnoticed. The card should be replaced, and the payment is genuine.

                GT-03 needs transfers between accounts, which this data does not contain. It is tested with sample data in [queries.md](queries.md).

                ## The triangulation template of the brief

                | Template | Genuine deliveries | Matches | Share |
                |---|---:|---:|---:|
                | As written on p.12 | %,d | %,d | %.2f%% |
                | With our condition that nobody lives at the address | %,d | %,d | %.2f%% |

                A family with one tablet and one home looks exactly like the example of the brief.

                ## Communities

                %d nights. The lowest modularity was %.3f, so the threshold of %.1f was always met. On the last night %d communities were suspicious.

                ## What a delay of the graph costs

                Fraud of the holdout days, by the time since the previous fraud at the same device, IP address or delivery address. A link that is younger than the delay is not in the graph yet.

                | Previous fraud at the same place | Transactions | Share |
                |---|---:|---:|
                """, triangles[0], triangles[1], 100.0 * triangles[1] / triangles[0], triangles[0], triangles[2], 100.0 * triangles[2] / triangles[0], nights, modularity, policy.communities().modularityAtLeast(), suspicious));
        String[] names = {"none", "up to 1 s before", "1 to 2 s", "2 to 5 s", "5 to 60 s", "more than 60 s"};
        for (int i = 0; i < gaps.length; i++) {
            s.append(String.format(Locale.ROOT, "| %s | %d | %.1f%% |%n", names[i], gaps[i], 100.0 * gaps[i] / fraud));
        }
        s.append("\n## Graph score as evidence\n\nMeasured on the calibration days. The table for the graph in the scoring policy uses these figures.\n\n| Graph score | Transactions | Fraud |\n|---|---:|---:|\n");
        evidence.forEach((k, n) -> s.append(String.format(Locale.ROOT, "| %s | %,d | %.2f%% |%n", k == 0 ? "0" : (k * 200 - 199) + " to " + k * 200, n[0] + n[1], 100.0 * n[1] / (n[0] + n[1]))));
        return s.toString();
    }

    private static int n(Row r, String reason) {
        return r.reasons.getOrDefault(reason, 0);
    }
}
