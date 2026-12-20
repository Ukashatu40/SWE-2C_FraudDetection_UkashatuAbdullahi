package com.shieldpay.fraud.risk;

import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.AggregationStrategy;
import com.shieldpay.fraud.events.v1.Engine;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** configs/risk-scoring/policy.yaml, checked when it is loaded. Immutable. */
public record RiskPolicy(String version, Set<Engine> enabled, List<Scoped<AggregationStrategy>> strategies, List<Scoped<Map<Engine, Double>>> weights, double prior, Map<Engine, Double> trust,
                         Map<Engine, double[][]> evidence, List<Scoped<Profile>> profiles, Map<Engine, Fallback> fallbacks, int nothingKnownScore, int graphStepUpFrom) {

    /** Null matches everything. */
    public record Scope(String market, Channel channel, String product) {

        boolean matches(EnrichedTransaction tx) {
            return (market == null || market.equals(tx.getCore().getMarket())) && (channel == null || channel == tx.getCore().getChannel())
                    && (product == null || product.equals(tx.getCard().getProductType()));
        }

        int keys() {
            return (market == null ? 0 : 1) + (channel == null ? 0 : 1) + (product == null ? 0 : 1);
        }
    }

    public record Scoped<T>(Scope scope, T value) {}

    public record Profile(String id, int approveBelow, int reviewFrom, int declineFrom) {

        public Profile {
            if (approveBelow <= 0 || approveBelow > reviewFrom || reviewFrom > declineFrom || declineFrom > 1000) {
                throw new IllegalArgumentException("the limits of profile " + id + " are not in order");
            }
        }

        Profile approvingBelow(int limit) {
            return limit >= approveBelow ? this : new Profile(id, limit, reviewFrom, declineFrom);
        }
    }

    public record Fallback(int margin, int approveBelow, int partialMargin, int partialApproveBelow) {}

    private static final Map<String, Engine> ENGINES = Map.of("rules", Engine.ENGINE_RULES, "ml", Engine.ENGINE_ML, "graph", Engine.ENGINE_GRAPH);

    public static RiskPolicy load(Path configs) {
        try {
            return parse(new YAMLMapper().readTree(Files.readString(configs.resolve("risk-scoring/policy.yaml"))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static RiskPolicy parse(JsonNode root) {
        Set<Engine> enabled = EnumSet.noneOf(Engine.class);
        ENGINES.forEach((name, engine) -> {
            if (root.get("engines").get(name).get("enabled").asBoolean()) {
                enabled.add(engine);
            }
        });
        var strategies = scoped(root.get("aggregation"), n -> AggregationStrategy.valueOf("AGGREGATION_STRATEGY_" + n.get("strategy").asString().toUpperCase(Locale.ROOT)));
        var weights = scoped(root.get("weights"), n -> {
            Map<Engine, Double> w = perEngine(n, JsonNode::asDouble);
            if (Math.abs(w.values().stream().mapToDouble(d -> d).sum() - 1) > 1e-9) {
                throw new IllegalArgumentException("weights must add up to 1: " + n);
            }
            return w;
        });
        var profiles = scoped(root.get("profiles"), n -> new Profile(n.get("id").asString(), n.get("approve_below").asInt(), n.get("review_from").asInt(), n.get("decline_from").asInt()));
        Set<Object> seen = new HashSet<>();
        profiles.forEach(p -> {
            if (!seen.add(p.scope()) | !seen.add(p.value().id())) {
                throw new IllegalArgumentException("two profiles with the same scope or id: " + p.value().id());
            }
        });
        for (List<? extends Scoped<?>> list : List.of(strategies, weights, profiles)) {
            if (list.stream().noneMatch(s -> s.scope().keys() == 0)) {
                throw new IllegalArgumentException("an entry without market, channel and product is needed, or some transactions match nothing");
            }
        }
        JsonNode b = root.get("bayesian");
        Map<Engine, double[][]> evidence = perEngine(b.get("evidence"), RiskPolicy::table);
        double prior = b.get("prior").asDouble();
        Map<Engine, Fallback> fallbacks = perEngine(root.get("fallbacks"), n -> new Fallback(n.get("margin").asInt(), n.get("approve_below").asInt(), n.get("partial_margin").asInt(), n.get("partial_approve_below").asInt()));
        if (fallbacks.values().stream().anyMatch(f -> Math.min(f.approveBelow(), f.partialApproveBelow()) <= 1000 * prior)) {
            throw new IllegalArgumentException("a fallback limit at or below the prior would stop every customer");
        }
        return new RiskPolicy(root.get("version").asString(), Set.copyOf(enabled), strategies, weights, prior, perEngine(b.get("trust"), JsonNode::asDouble), evidence, profiles,
                fallbacks, root.at("/fallbacks/all/score").asInt(), root.at("/minimum/graph_step_up_from").asInt(1001));
    }

    private static double[][] table(JsonNode rows) {
        double[][] table = new double[rows.size()][];
        for (int i = 0; i < table.length; i++) {
            table[i] = new double[] {rows.get(i).get(0).asDouble(), rows.get(i).get(1).asDouble()};
            if (i > 0 && (table[i][0] <= table[i - 1][0] || table[i][1] < table[i - 1][1])) {
                throw new IllegalArgumentException("a higher score must not mean less fraud: " + rows);
            }
        }
        return table;
    }

    private static <T> List<Scoped<T>> scoped(JsonNode list, Function<JsonNode, T> value) {
        List<Scoped<T>> result = new ArrayList<>();
        for (JsonNode n : list) {
            result.add(new Scoped<>(new Scope(text(n, "market"), n.has("channel") ? Channel.valueOf("CHANNEL_" + n.get("channel").asString()) : null, text(n, "product")), value.apply(n)));
        }
        return List.copyOf(result);
    }

    private static <T> Map<Engine, T> perEngine(JsonNode n, Function<JsonNode, T> value) {
        Map<Engine, T> result = new EnumMap<>(Engine.class);
        ENGINES.forEach((name, engine) -> {
            if (n.has(name)) {
                result.put(engine, value.apply(n.get(name)));
            }
        });
        return result;
    }

    private static String text(JsonNode n, String key) {
        return n.has(key) ? n.get(key).asString() : null;
    }

    static <T> T first(List<Scoped<T>> list, EnrichedTransaction tx) {
        return list.stream().filter(s -> s.scope().matches(tx)).findFirst().orElseThrow().value();
    }

    /** The most specific profile. With the same number of keys, the first one in the file. */
    Profile profile(EnrichedTransaction tx) {
        Scoped<Profile> best = null;
        for (Scoped<Profile> p : profiles) {
            if (p.scope().matches(tx) && (best == null || p.scope().keys() > best.scope().keys())) {
                best = p;
            }
        }
        return best.value();
    }

    /** The same policy with one strategy for everything. Used to compare strategies. */
    public RiskPolicy withStrategy(AggregationStrategy strategy) {
        return new RiskPolicy(version, enabled, List.of(new Scoped<>(new Scope(null, null, null), strategy)), weights, prior, trust, evidence, profiles, fallbacks, nothingKnownScore, graphStepUpFrom);
    }
}
