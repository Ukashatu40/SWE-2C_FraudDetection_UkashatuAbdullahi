package com.shieldpay.fraud.graph;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** configs/graph/policy.yaml, checked when it is loaded. Immutable. */
public record GraphPolicy(String version, Lookup lookup, List<Template> templates, Strengths strengths, Communities communities, int updateBatch, long pollMillis, int retentionDays, int retentionBatch) {

    /** {@code publicAbove}: with more people than this a node of that type is public and is not followed. */
    public record Lookup(Map<String, Integer> publicAbove, int growthDays, int growthMoreThan, int youngAccountDays) {

        /** Counting people stops here, so a node with a million of them costs no more than one with 51. */
        public int scan() {
            return publicAbove.values().stream().mapToInt(i -> i).max().orElseThrow() + 1;
        }
    }

    /** {@code size}: smallest group that counts, or 0 when the query has no such limit. */
    public record Template(String id, String name, String file, List<String> needs, double strength, int size) {}

    public record Strengths(List<Double> hops, double growth, double community, int victimsShownFrom) {}

    public record Communities(double modularityAtLeast, int customersAtLeast, double conductanceAtMost, double youngShare, double youngSuspicion, double suspiciousFrom, int centralityTop, int betweennessSample,
                              int concurrency) {}

    public static GraphPolicy load(Path configs) {
        try {
            return parse(new YAMLMapper().readTree(Files.readString(configs.resolve("graph/policy.yaml"))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static GraphPolicy parse(JsonNode root) {
        JsonNode l = root.get("lookup");
        Map<String, Integer> publicAbove = new LinkedHashMap<>();
        l.get("public_above").properties().forEach(e -> publicAbove.put(e.getKey(), e.getValue().asInt()));
        List<Template> templates = new ArrayList<>();
        root.get("templates").properties().forEach(e -> {
            JsonNode t = e.getValue();
            List<String> needs = new ArrayList<>();
            t.get("needs").forEach(n -> needs.add(n.asString()));
            int size = t.has("customers") ? t.get("customers").asInt() : t.has("payers") ? t.get("payers").asInt() : t.has("cards") ? t.get("cards").asInt() : 0;
            templates.add(new Template(e.getKey(), t.get("name").asString(), t.get("file").asString(), List.copyOf(needs), strength(t.get("strength")), size));
        });
        JsonNode s = root.get("score");
        List<Double> hops = new ArrayList<>();
        s.get("hops").forEach(h -> hops.add(strength(h)));
        for (int i = 1; i < hops.size(); i++) {
            if (hops.get(i) > hops.get(i - 1)) {
                throw new IllegalArgumentException("more distance must not mean more risk: " + hops);
            }
        }
        JsonNode c = root.get("communities");
        return new GraphPolicy(root.get("version").asString(), new Lookup(Map.copyOf(publicAbove), l.at("/growth/days").asInt(), l.at("/growth/more_than").asInt(), l.get("young_account_days").asInt()), List.copyOf(templates),
                new Strengths(List.copyOf(hops), strength(s.get("growth")), strength(s.get("community")), s.get("victims_shown_from").asInt()),
                new Communities(c.get("modularity_at_least").asDouble(), c.get("customers_at_least").asInt(), c.get("conductance_at_most").asDouble(), c.get("young_share").asDouble(), strength(c.get("young_suspicion")),
                        c.get("suspicious_from").asDouble(), c.get("centrality_top").asInt(), c.get("betweenness_sample").asInt(), c.get("concurrency").asInt()),
                root.at("/updates/batch").asInt(), root.at("/updates/poll_ms").asLong(), root.at("/retention/days").asInt(), root.at("/retention/batch").asInt());
    }

    /** 1 would mean certainty, and no other evidence could change it. */
    private static double strength(JsonNode n) {
        double value = n.asDouble(-1);
        if (value < 0 || value >= 1) {
            throw new IllegalArgumentException("a strength must be at least 0 and below 1: " + n);
        }
        return value;
    }

    public Template template(String id) {
        return templates.stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
    }
}
