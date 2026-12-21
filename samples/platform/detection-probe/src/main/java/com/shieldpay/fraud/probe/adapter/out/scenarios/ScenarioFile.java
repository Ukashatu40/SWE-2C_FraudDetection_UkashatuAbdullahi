package com.shieldpay.fraud.probe.adapter.out.scenarios;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.JsonFormat;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.probe.application.Scenario;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads configs/monitoring/detection-probe.yaml. A field that the contract does not know stops the start. */
public record ScenarioFile(Duration every, List<Scenario> scenarios) {

    /** Payments of one scenario lie this far apart, and the last one is now. */
    private static final Duration GAP = Duration.ofSeconds(20);

    public static ScenarioFile load(Path configs) {
        try {
            JsonNode root = new YAMLMapper().readTree(Files.readString(configs.resolve("monitoring/detection-probe.yaml")));
            List<Scenario> scenarios = new ArrayList<>();
            for (JsonNode s : root.get("scenarios")) {
                Template template = new Template(s.get("id").asString(), s.get("fraud").asBoolean(), steps((ObjectNode) root.get("defaults"), s.get("steps")));
                template.payments("check", Instant.now());
                scenarios.add(template);
            }
            return new ScenarioFile(Duration.ofSeconds(root.get("every_s").asLong()), List.copyOf(scenarios));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every step as complete JSON: the defaults with its own changes on top. */
    private static List<String> steps(ObjectNode defaults, JsonNode steps) {
        List<String> result = new ArrayList<>();
        for (JsonNode changes : steps) {
            result.add(merge(defaults.deepCopy(), changes).toString());
        }
        return result;
    }

    private static ObjectNode merge(ObjectNode into, JsonNode changes) {
        changes.properties().forEach(e -> into.set(e.getKey(), into.get(e.getKey()) instanceof ObjectNode inner && e.getValue().isObject() ? merge(inner, e.getValue()) : e.getValue()));
        return into;
    }

    private record Template(String id, boolean fraud, List<String> steps) implements Scenario {

        @Override
        public List<EnrichedTransaction> payments(String round, Instant now) {
            List<EnrichedTransaction> payments = new ArrayList<>();
            for (int i = 0; i < steps.size(); i++) {
                Instant at = now.minus(GAP.multipliedBy(steps.size() - 1L - i));
                Timestamp time = Timestamp.newBuilder().setSeconds(at.getEpochSecond()).setNanos(at.getNano()).build();
                var payment = EnrichedTransaction.newBuilder();
                try {
                    JsonFormat.parser().merge(steps.get(i).replace("{round}", round).replace("{scenario}", id).replace("{step}", Integer.toString(i + 1)), payment);
                } catch (InvalidProtocolBufferException e) {
                    throw new IllegalArgumentException("scenario " + id + ": " + e.getMessage(), e);
                }
                payment.getCoreBuilder().setReceivedAt(time).setTransactionTime(time);
                payments.add(payment.build());
            }
            return payments;
        }
    }
}
