package com.shieldpay.fraud.rules;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads a rule set from rule-set.yaml and the catalogue next to it. */
public final class RuleSetFiles {

    private RuleSetFiles() {}

    public static RuleSet load(Path rulesDirectory, RuleCompiler compiler) {
        YAMLMapper yaml = new YAMLMapper();
        Map<String, Rule> rules = new HashMap<>();
        try (Stream<Path> files = Files.list(rulesDirectory.resolve("catalogue"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".yaml")).sorted().toList()) {
                for (JsonNode definition : yaml.readTree(Files.readString(file)).get("rules")) {
                    Rule rule = compiler.compile(definition);
                    if (rules.put(rule.ref(), rule) != null) {
                        throw new IllegalArgumentException("defined twice: " + rule.ref());
                    }
                }
            }
            JsonNode set = yaml.readTree(Files.readString(rulesDirectory.resolve("rule-set.yaml")));
            return new RuleSet(set.get("rule_set_version").asString(), Instant.parse(set.get("active_from").asString()),
                    pick(set.get("active"), rules), pick(set.get("shadow"), rules));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Rule> pick(JsonNode refs, Map<String, Rule> rules) {
        List<Rule> result = new ArrayList<>();
        for (JsonNode ref : refs) {
            Rule rule = rules.get(ref.asString());
            if (rule == null) {
                throw new IllegalArgumentException("the rule set names an unknown rule version: " + ref.asString());
            }
            result.add(rule);
        }
        return result;
    }
}
