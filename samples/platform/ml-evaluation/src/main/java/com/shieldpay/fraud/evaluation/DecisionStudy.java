package com.shieldpay.fraud.evaluation;

import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.IpEnrichment;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import com.shieldpay.fraud.events.v1.AggregationStrategy;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.InMemoryWindows;
import com.shieldpay.fraud.ml.Deployment;
import com.shieldpay.fraud.ml.Drift;
import com.shieldpay.fraud.ml.DriftWindow;
import com.shieldpay.fraud.ml.FeatureAssembler;
import com.shieldpay.fraud.ml.ModelPackage;
import com.shieldpay.fraud.ml.ModelScorer;
import com.shieldpay.fraud.ml.onnx.OnnxRunner;
import com.shieldpay.fraud.risk.Decider;
import com.shieldpay.fraud.risk.RiskPolicy;
import com.shieldpay.fraud.risk.Signals;
import com.shieldpay.fraud.rules.Facts;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleEvaluator;
import com.shieldpay.fraud.rules.RuleSet;
import com.shieldpay.fraud.rules.RuleSetFiles;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import com.shieldpay.fraud.simulation.DatasetFile;
import com.shieldpay.fraud.simulation.LabelledTransaction;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Replays the holdout days through rules, model and decision code of production, once for every strategy and once for
 * every failure. This is where the accuracy figures of the fallback matrix (p.25) come from.
 *
 * <p>The answers of the graph come from GraphReplay (graph-study.sh), because they need a database.
 *
 * <p>Arguments: configuration directory, dataset directory, model directory, report file.
 */
public final class DecisionStudy {

    /** Counts per action: 0 approve, 1 step-up, 2 review, 3 decline. */
    private static final class Tally {
        final long[] genuine = new long[4];
        final long[] fraud = new long[4];
        double approvedFraudInr;
        double fraudInr;

        void add(LabelledTransaction item, DecisionAction action) {
            int i = action.getNumber() - 1;
            double inr = item.transaction().getBaseAmount().getAmountMinor() / 100.0;
            if (item.fraud()) {
                fraud[i]++;
                fraudInr += inr;
                approvedFraudInr += i == 0 ? inr : 0;
            } else {
                genuine[i]++;
            }
        }

        String row(String name) {
            double f = sum(fraud);
            double g = sum(genuine);
            return String.format(Locale.ROOT, "| %s | %.1f%% | %.1f%% | %.1f%% | %.2f%% | %.3f%% | %.3f%% |%n", name, 100 * (1 - fraud[0] / f), 100 * fraud[3] / f, 100 * (1 - approvedFraudInr / fraudInr),
                    100 * genuine[1] / g, 100 * genuine[2] / g, 100 * genuine[3] / g);
        }

        private static double sum(long[] a) {
            return a[0] + a[1] + a[2] + a[3];
        }
    }

    /** Fraud and genuine transactions that would not be approved at each possible approval limit. */
    private static final class Limits {
        static final int[] VALUES = {10, 20, 30, 50, 100, 150, 200};
        final long[][] stopped = new long[2][VALUES.length];
        final long[] total = new long[2];

        void add(LabelledTransaction item, RiskDecision.Builder d, Signals s) {
            int k = item.fraud() ? 1 : 0;
            boolean always = s.rules().map(r -> r.getBlockRequested() || r.getStepUpRequested()).orElse(false);
            total[k]++;
            for (int i = 0; i < VALUES.length; i++) {
                stopped[k][i] += always || d.getRiskScore() - d.getSafetyMarginApplied() >= VALUES[i] ? 1 : 0;
            }
        }

        String row(String name) {
            StringBuilder s = new StringBuilder("| ").append(name);
            for (int i = 0; i < VALUES.length; i++) {
                s.append(String.format(Locale.ROOT, " | %.1f%% / %.2f%%", 100.0 * stopped[1][i] / total[1], 100.0 * stopped[0][i] / total[0]));
            }
            return s.append(" |\n").toString();
        }
    }

    private static final String HEADER = "| %s | Fraud not approved | Fraud declined | Fraud amount not approved | Genuine: step-up | Genuine: review | Genuine: declined |%n|---|---:|---:|---:|---:|---:|---:|%n";

    private final RuleEvaluator evaluator = new RuleEvaluator(Long.MAX_VALUE, (rule, result, nanos) -> { });
    private final FeatureRegistry registry;
    private final ReferenceData reference;
    private final RuleSet rules;
    private final FeatureAssembler assembler;
    private final ModelScorer scorer;

    private DecisionStudy(Path configs, Path models) {
        registry = FeatureRegistry.load(configs.resolve("features/windows.yaml"));
        reference = ReferenceData.load(configs.resolve("rules/reference-sample.yaml"));
        rules = RuleSetFiles.load(configs.resolve("rules"), new RuleCompiler(configs.resolve("rules/rule.schema.json"), registry));
        assembler = FeatureAssembler.load(configs, registry, reference.countries());
        Path champion = models.resolve(Deployment.load(configs).champion());
        scorer = new ModelScorer(ModelPackage.load(champion, assembler.names()), new OnnxRunner(champion), assembler.names());
    }

    public static void main(String[] args) throws Exception {
        Path configs = Path.of(args[0]);
        JsonNode split = new YAMLMapper().readTree(Files.readString(configs.resolve("ml/training.yaml"))).get("split");
        String report = new DecisionStudy(configs, Path.of(args[2])).run(RiskPolicy.load(configs), DatasetFile.read(Path.of(args[1])), graphAnswers(Path.of(args[1]).resolve("graph-signals.bin")), split,
                fingerprint(configs, Path.of(args[2])));
        Files.createDirectories(Path.of(args[3]).getParent());
        Files.writeString(Path.of(args[3]), report);
        System.out.println(report);
    }

    /** SHA-256 over every file that influences the result. samples/ml/ml_lib.py computes the same value. */
    private static String fingerprint(Path configs, Path models) throws Exception {
        List<Path> files = new ArrayList<>(Fingerprints.sorted(configs.resolve("rules/catalogue")));
        for (String f : List.of("rules/rule-set.yaml", "rules/reference-sample.yaml", "features/windows.yaml", "ml/features.yaml", "ml/training.yaml", "ml/deployment.yaml", "risk-scoring/policy.yaml")) {
            files.add(configs.resolve(f));
        }
        files.add(models.resolve(Deployment.load(configs).champion()).resolve("model.json"));
        files.addAll(Fingerprints.graphFiles(configs)); // graph-signals.bin depends on them
        return Fingerprints.of(files);
    }

    private static Map<String, AnalyseRelationshipsResponse> graphAnswers(Path file) throws IOException {
        if (!Files.exists(file)) {
            throw new IllegalStateException(file + " is missing: run graph-study.sh first");
        }
        Map<String, AnalyseRelationshipsResponse> answers = new HashMap<>();
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            for (EnrichedTransaction id = EnrichedTransaction.parseDelimitedFrom(in); id != null; id = EnrichedTransaction.parseDelimitedFrom(in)) {
                answers.put(id.getCore().getTransactionId(), AnalyseRelationshipsResponse.parseDelimitedFrom(in));
            }
        }
        return answers;
    }

    private Optional<EvaluateResponse> rules(EnrichedTransaction tx, Map<String, Object> store, Set<String> lost) {
        var o = evaluator.evaluate(rules.active(), new Facts(tx, store, lost, reference), false);
        return Optional.of(EvaluateResponse.newBuilder().setRuleScore(o.score()).addAllResults(o.results()).setBlockRequested(o.blockRequested()).setStepUpRequested(o.stepUpRequested()).setDegraded(o.degraded()).build());
    }

    private ScoreResponse ml(EnrichedTransaction tx, Map<String, Object> store, Set<String> lost, List<DriftWindow> drift) {
        FeatureAssembler.Input input = assembler.assemble(tx, store, lost);
        ModelScorer.Prediction p = scorer.score(input);
        drift.forEach(d -> d.add(tx.getCore().getReceivedAt().getSeconds(), p.input(), p.combined().beforeNovelty()));
        return ScoreResponse.newBuilder().setMlScore(p.score()).addAllMissingFeatures(input.unavailable()).build();
    }

    private String run(RiskPolicy policy, List<LabelledTransaction> history, Map<String, AnalyseRelationshipsResponse> graph, JsonNode split, String fingerprint) {
        Map<String, Decider> strategies = new LinkedHashMap<>();
        strategies.put("Weighted linear", new Decider(policy.withStrategy(AggregationStrategy.AGGREGATION_STRATEGY_WEIGHTED_LINEAR)));
        strategies.put("Maximum of signals", new Decider(policy.withStrategy(AggregationStrategy.AGGREGATION_STRATEGY_MAX)));
        strategies.put("Bayesian", new Decider(policy.withStrategy(AggregationStrategy.AGGREGATION_STRATEGY_BAYESIAN)));
        Decider configured = new Decider(policy);
        Map<String, Tally> byStrategy = new LinkedHashMap<>();
        Map<String, Tally> byFailure = new LinkedHashMap<>();
        Map<String, long[]> byPattern = new TreeMap<>();
        Map<String, Limits> limits = new LinkedHashMap<>();
        Map<Integer, long[]> evidence = new TreeMap<>();
        Set<String> everything = new HashSet<>(registry.batchFeatures());
        registry.features().forEach(f -> everything.add(f.name()));
        ModelPackage.Reference training = scorer.model().reference();
        DriftWindow day = new DriftWindow(training, Duration.ofHours(24));
        DriftWindow hour = new DriftWindow(training, Duration.ofHours(1));
        DriftWindow dearer = new DriftWindow(training, Duration.ofHours(24));
        DriftWindow online = new DriftWindow(training, Duration.ofHours(24));
        List<Drift.Result> hourly = new ArrayList<>();
        List<Drift.Result> rolling = new ArrayList<>();
        InMemoryWindows windows = new InMemoryWindows(registry);
        long first = history.getFirst().transaction().getCore().getReceivedAt().getSeconds();
        long lastHour = -1;
        for (LabelledTransaction item : history) {
            EnrichedTransaction tx = item.transaction();
            Map<String, Object> store = windows.apply(tx, true, registry.features());
            store.putAll(item.batchFeatures());
            long at = tx.getCore().getReceivedAt().getSeconds();
            long d = (at - first) / 86_400;
            if (d >= split.at("/calibration/0").asInt() && d <= split.at("/calibration/1").asInt()) {
                long[] n = evidence.computeIfAbsent(Math.min(6, (rules(tx, store, Set.of()).orElseThrow().getRuleScore() + 99) / 100), k -> new long[2]);
                n[item.fraud() ? 1 : 0]++;
            }
            if (d < split.at("/holdout/0").asInt() || d > split.at("/holdout/1").asInt()) {
                continue;
            }
            if (at / 3600 != lastHour && lastHour >= 0) {
                hourly.add(hour.compare());
                if (d > split.at("/holdout/0").asInt()) {
                    rolling.add(day.compare());
                }
            }
            lastHour = at / 3600;
            var r = rules(tx, store, Set.of());
            var m = Optional.of(ml(tx, store, Set.of(), List.of(day, hour)));
            var g = Optional.of(Objects.requireNonNull(graph.get(tx.getCore().getTransactionId()), "graph-signals.bin belongs to other data: run graph-study.sh again"));
            Signals all = new Signals(r, m, g);
            strategies.forEach((name, decider) -> byStrategy.computeIfAbsent(name, k -> new Tally()).add(item, decider.decide(tx, all).getAction()));
            EnrichedTransaction noProfile = tx.toBuilder().setProfile(ProfileSummary.newBuilder().setIsDefaultProfile(true)).build();
            EnrichedTransaction noDeviceRisk = tx.hasDevice() ? tx.toBuilder().setDevice(tx.getDevice().toBuilder().clear().setLookupSkipped(true)).build() : tx;
            EnrichedTransaction noLookups = noDeviceRisk.toBuilder().setProfile(noProfile.getProfile()).setIp(IpEnrichment.newBuilder().setIpHash(tx.getIp().getIpHash())).build();
            Map<String, Signals> failures = new LinkedHashMap<>();
            failures.put("Nothing", all);
            failures.put("anomaly-detection", new Signals(r, Optional.empty(), g));
            failures.put("rule-engine", new Signals(Optional.empty(), m, g));
            failures.put("graph-analysis", new Signals(r, m, Optional.empty()));
            failures.put("rule-engine and anomaly-detection", new Signals(Optional.empty(), Optional.empty(), g));
            failures.put("all three engines", new Signals(Optional.empty(), Optional.empty(), Optional.empty()));
            failures.put("feature-store", new Signals(rules(tx, Map.of(), everything), Optional.of(ml(tx, Map.of(), everything, List.of())), g));
            failures.put("customer-profile", new Signals(rules(noProfile, store, Set.of()), Optional.of(ml(noProfile, store, Set.of(), List.of())), g));
            failures.put("device-risk lookup", new Signals(rules(noDeviceRisk, store, Set.of()), Optional.of(ml(noDeviceRisk, store, Set.of(), List.of())), g));
            failures.put("profile, device risk and location (transaction-ingestion today)", new Signals(rules(noLookups, store, Set.of()), Optional.of(ml(noLookups, store, Set.of(), List.of())), g));
            failures.forEach((name, s) -> {
                RiskDecision.Builder decision = configured.decide(tx, s);
                byFailure.computeIfAbsent(name, k -> new Tally()).add(item, decision.getAction());
                limits.computeIfAbsent(name, k -> new Limits()).add(item, decision, s);
                if (item.fraud() && (name.equals("Nothing") || name.equals("graph-analysis"))) {
                    int offset = name.equals("Nothing") ? 0 : 4; // the last four without the graph
                    byPattern.computeIfAbsent(item.pattern().replace('_', ' '), k -> new long[8])[offset + decision.getAction().getNumber() - 1]++;
                }
            });
            ml(tx.toBuilder().setBaseAmount(tx.getBaseAmount().toBuilder().setAmountMinor(tx.getBaseAmount().getAmountMinor() * 2)).build(), store, Set.of(), List.of(dearer));
            if (tx.getCore().getChannel() == Channel.CHANNEL_ECOMMERCE) {
                ml(tx, store, Set.of(), List.of(online));
            }
        }
        return report(policy, fingerprint, byStrategy, byPattern, byFailure, limits, evidence, hourly, rolling, dearer.compare(), online.compare());
    }

    private String report(RiskPolicy policy, String fingerprint, Map<String, Tally> byStrategy, Map<String, long[]> byPattern, Map<String, Tally> byFailure, Map<String, Limits> limits, Map<Integer, long[]> evidence, List<Drift.Result> hourly,
                          List<Drift.Result> rolling, Drift.Result dearer, Drift.Result online) {
        StringBuilder s = new StringBuilder("# Decision study (generated)\n\nGenerated by samples/platform/ml-evaluation from synthetic data. Do not edit by hand.\n\n");
        Tally base = byFailure.get("Nothing");
        s.append(String.format(Locale.ROOT, "**SIMULATED.** The holdout days run through the rule engine, the model and the decision code of production. The data is invented, so only the differences between rows mean something. %,d genuine and %,d fraudulent transactions. Policy %s, model %s, rule set %s, configuration fingerprint `%s`. The answers of the graph come from [graph-study.md](../08-graph/graph-study.md).%n%n",
                (long) Tally.sum(base.genuine), (long) Tally.sum(base.fraud), policy.version(), scorer.model().version(), rules.version(), fingerprint));
        s.append("\"Not approved\" means step-up, review or decline. How many fraudsters fail a step-up is not known.\n\n## Strategies\n\n").append(String.format(HEADER, "Strategy"));
        byStrategy.forEach((name, t) -> s.append(t.row(name)));
        s.append("\n## By fraud pattern\n\nWith the configured strategy and all services running. The last two columns show the same without graph-analysis.\n\n| Pattern | Transactions | Approved | Step-up | Review | Declined | Without graph: approved | Without graph: declined |\n|---|---:|---:|---:|---:|---:|---:|---:|\n");
        byPattern.forEach((name, n) -> s.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %d | %d | %d | %d |%n", name, n[0] + n[1] + n[2] + n[3], n[0], n[1], n[2], n[3], n[4], n[7])));
        s.append("\n## What a failure costs\n\n").append(String.format(HEADER, "Not available"));
        byFailure.forEach((name, t) -> s.append(t.row(name)));
        s.append("\n## Approval limit during a failure\n\nFraud not approved / genuine transactions not approved, when everything below the limit is approved. The limits of the fallbacks in policy.yaml were chosen from this table: as strict as possible while at most about 2% of genuine customers are asked for a step-up.\n\n| Not available");
        for (int v : Limits.VALUES) {
            s.append(" | ").append(v);
        }
        s.append(" |\n|---").append("|---:".repeat(Limits.VALUES.length)).append("|\n");
        limits.entrySet().stream().filter(e -> !Set.of("rule-engine and anomaly-detection", "all three engines").contains(e.getKey())).forEach(e -> s.append(e.getValue().row(e.getKey())));
        s.append("\n## Rule score as evidence\n\nMeasured on the calibration days. The Bayesian table in policy.yaml uses these figures.\n\n| Rule score | Transactions | Fraud |\n|---|---:|---:|\n");
        evidence.forEach((bucket, n) -> s.append(String.format(Locale.ROOT, "| %s | %,d | %.2f%% |%n", bucket == 0 ? "0" : bucket == 6 ? "over 500" : (bucket * 100 - 99) + " to " + bucket * 100, n[0] + n[1], 100.0 * n[1] / (n[0] + n[1]))));
        s.append("\n## Drift monitor\n\nThe holdout days contain no drift, so every alert in the first two rows is false. The hour and the weekend flag are not watched.\n\n| Comparison with the training data | Checks | Checks with an alert (PSI over 0.25) | Features over 0.25 | Largest KS distance |\n|---|---:|---:|---|---:|\n");
        s.append(drift("Each hour by itself", hourly)).append(drift("The last 24 hours, checked every hour", rolling)).append(drift("All amounts twice as high, last 24 hours", List.of(dearer)))
                .append(drift("Card-present traffic disappears, last 24 hours", List.of(online)));
        return s.toString();
    }

    private String drift(String name, List<Drift.Result> results) {
        Map<String, Integer> over = new TreeMap<>();
        Set<String> watched = assembler.watched();
        int alerts = 0;
        double ks = 0;
        for (var r : results) {
            boolean alert = false;
            for (int i = 0; i < r.psi().length; i++) {
                if (r.psi()[i] > 0.25 && watched.contains(assembler.names().get(i))) {
                    over.merge(assembler.names().get(i), 1, Integer::sum);
                    alert = true;
                }
            }
            alerts += alert ? 1 : 0;
            ks = Math.max(ks, r.ks());
        }
        List<String> top = over.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(6).map(Map.Entry::getKey).toList();
        return String.format(Locale.ROOT, "| %s | %d | %d | %s | %.3f |%n", name, results.size(), alerts, top.isEmpty() ? "none" : String.join(", ", top) + (over.size() > 6 ? " and " + (over.size() - 6) + " more" : ""), ks);
    }
}
