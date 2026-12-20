package com.shieldpay.fraud.rules;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.shieldpay.fraud.common.v1.Severity;
import com.shieldpay.fraud.events.v1.RuleActionDetail;
import com.shieldpay.fraud.events.v1.RuleActionType;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.FeatureRegistry.Feature;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;

/**
 * Turns a rule definition into a {@link Rule}. Everything that can be wrong with a definition is found here,
 * so evaluation never meets an unknown field, an unregistered window or a bad pattern.
 */
public final class RuleCompiler {

    private final Schema schema;
    private final FeatureRegistry registry;

    public RuleCompiler(Path schemaFile, FeatureRegistry registry) {
        try {
            this.schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(Files.readString(schemaFile), InputFormat.JSON);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.registry = registry;
    }

    public Rule compile(JsonNode d) {
        var errors = schema.validate(d);
        if (!errors.isEmpty()) {
            throw new InvalidRuleException(d.path("rule_id").asString("?"), errors.stream().map(Object::toString).toList());
        }
        String id = d.get("rule_id").asString();
        try {
            Set<String> features = new HashSet<>();
            Set<String> uses = new HashSet<>();
            Condition when = condition(d.get("when"), d.get("entity_scope").asString(), features, uses);
            JsonNode applies = d.path("applies_to");
            return new Rule(id, d.get("version").asInt(), d.get("name").asString(), d.get("category").asString(),
                    Severity.valueOf("SEVERITY_" + d.get("severity").asString().toUpperCase()), d.get("priority").asInt(), d.path("short_circuit").asBoolean(false),
                    new Condition.Applicability(texts(applies.path("markets")), texts(applies.path("channels")), texts(applies.path("card_products"))),
                    when, actions(d.get("actions")), (long) (d.get("max_evaluation_time_ms").asDouble() * 1_000_000), Set.copyOf(features), Set.copyOf(uses));
        } catch (IllegalArgumentException e) {
            throw new InvalidRuleException(id, List.of(String.valueOf(e.getMessage())));
        }
    }

    private Condition condition(JsonNode n, String scope, Set<String> features, Set<String> uses) {
        if (n.has("and")) {
            return new Condition.And(conditions(n.get("and"), scope, features, uses));
        }
        if (n.has("or")) {
            return new Condition.Or(conditions(n.get("or"), scope, features, uses));
        }
        if (n.has("not")) {
            return new Condition.Not(condition(n.get("not"), scope, features, uses));
        }
        String field = n.get("field").asString();
        String name = field;
        Function<Facts, Object> value;
        if (n.has("temporal_window")) {
            JsonNode w = n.get("temporal_window");
            Feature feature = registry.find(scope, w.path("stream").asString(null), w.get("aggregate").asString(), w.path("distinct").asBoolean(false), field,
                    FeatureRegistry.duration(w.get("duration").asString())).orElseThrow(() -> new IllegalArgumentException("window over " + field + " is not registered: " + w));
            if (!registry.stream(feature.stream()).scope().equals(scope)) {
                throw new IllegalArgumentException("stream " + feature.stream() + " is not kept per " + scope);
            }
            name = feature.name();
            features.add(name);
            String featureName = name;
            value = f -> f.features.get(featureName);
        } else if (field.startsWith("rules.")) {
            String other = field.split("\\.")[1];
            uses.add(other);
            value = f -> f.triggered.contains(other);
        } else {
            value = Fields.get(field);
            if (field.equals("derived.implied_speed_kmh")) {
                features.addAll(List.of("prev_present_country", "prev_present_age_s"));
            } else if (field.startsWith("feature.")) {
                features.add(field.substring("feature.".length()));
            }
        }
        return new Condition.Comparison(name, value, predicate(n));
    }

    private List<Condition> conditions(JsonNode array, String scope, Set<String> features, Set<String> uses) {
        List<Condition> result = new ArrayList<>();
        array.forEach(n -> result.add(condition(n, scope, features, uses)));
        return List.copyOf(result);
    }

    /** The returned function gives null when the value to compare with is itself missing. */
    private static Function<Facts, Predicate<Object>> predicate(JsonNode n) {
        String operator = n.get("operator").asString();
        if (n.has("value_from")) {
            String other = n.get("value_from").asString();
            Function<Facts, Object> resolver = Fields.get(other);
            return f -> {
                Object expected = resolver.apply(f);
                return expected == null ? null : compare(operator, expected);
            };
        }
        JsonNode v = n.get("value");
        Predicate<Object> fixed = switch (operator) {
            case "in", "not_in" -> {
                Set<Object> values = StreamSupport.stream(v.spliterator(), false).map(RuleCompiler::scalar).collect(Collectors.toUnmodifiableSet());
                yield operator.equals("in") ? values::contains : x -> !values.contains(x);
            }
            case "between" -> {
                double low = v.get(0).asDouble();
                double high = v.get(1).asDouble();
                yield x -> number(x) >= low && number(x) <= high;
            }
            case "regex" -> {
                // RE2 runs in linear time, so no pattern can stall the decision path.
                Pattern pattern;
                try {
                    pattern = Pattern.compile(v.asString());
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException("invalid regex: " + e.getMessage());
                }
                yield x -> pattern.matcher((String) x).find();
            }
            default -> compare(operator, scalar(v));
        };
        return f -> fixed;
    }

    private static Predicate<Object> compare(String operator, Object expected) {
        return switch (operator) {
            case "eq" -> x -> Objects.equals(x, expected);
            case "neq" -> x -> !Objects.equals(x, expected);
            case "gt" -> x -> number(x) > number(expected);
            case "gte" -> x -> number(x) >= number(expected);
            case "lt" -> x -> number(x) < number(expected);
            case "lte" -> x -> number(x) <= number(expected);
            default -> throw new IllegalArgumentException("operator " + operator + " needs a constant value");
        };
    }

    private static double number(Object x) {
        return (Double) x;
    }

    private static Object scalar(JsonNode v) {
        return v.isNumber() ? (Object) v.asDouble() : v.isBoolean() ? (Object) v.asBoolean() : v.asString();
    }

    private static List<RuleActionDetail> actions(JsonNode array) {
        List<RuleActionDetail> result = new ArrayList<>();
        for (JsonNode a : array) {
            result.add(RuleActionDetail.newBuilder().setType(RuleActionType.valueOf("RULE_ACTION_TYPE_" + a.get("type").asString().toUpperCase()))
                    .setScoreDelta(a.path("delta").asInt(0)).setStepUpMethod(a.path("method").asString(""))
                    .setNotifyChannel(a.path("channel").asString("")).setNotifyTemplate(a.path("template").asString("")).build());
        }
        return List.copyOf(result);
    }

    private static Set<String> texts(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).collect(Collectors.toUnmodifiableSet());
    }

    /** A definition that cannot become a rule, with every reason that was found. */
    public static final class InvalidRuleException extends RuntimeException {
        private final List<String> reasons;

        InvalidRuleException(String ruleId, List<String> reasons) {
            super(ruleId + ": " + String.join("; ", reasons));
            this.reasons = reasons;
        }

        public List<String> reasons() {
            return reasons;
        }
    }
}
