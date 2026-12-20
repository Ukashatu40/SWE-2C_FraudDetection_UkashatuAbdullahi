package com.shieldpay.fraud.simulation;

import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleSet;
import com.shieldpay.fraud.rules.RuleSetFiles;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Arguments: configuration directory, dataset directory, report file. */
public final class BacktestMain {

    private BacktestMain() {}

    public static void main(String[] args) throws Exception {
        Path configs = Path.of(args[0]);
        YAMLMapper yaml = new YAMLMapper();
        JsonNode settings = yaml.readTree(Files.readString(configs.resolve("rules/simulation.yaml")));
        JsonNode limits = yaml.readTree(Files.readString(configs.resolve("rules/lifecycle.yaml"))).at("/shadow/promote_when");
        FeatureRegistry registry = FeatureRegistry.load(configs.resolve("features/windows.yaml"));
        RuleSet rules = RuleSetFiles.load(configs.resolve("rules"), new RuleCompiler(configs.resolve("rules/rule.schema.json"), registry));
        Backtest backtest = new Backtest(registry, ReferenceData.load(configs.resolve("rules/reference-sample.yaml")), rules);
        BacktestResult result = backtest.run(DatasetFile.read(Path.of(args[1])), settings.get("warm_up_days").asInt());
        MarkdownReport.Context context = new MarkdownReport.Context(fingerprint(configs), settings.get("window_days").asInt(), settings.get("warm_up_days").asInt(),
                settings.get("step_up_stops_fraud").asDouble(), limits.get("max_alert_rate_increase").asDouble(), limits.get("max_false_positive_rate").asDouble());
        Files.writeString(Path.of(args[2]), MarkdownReport.render(result, context));
        System.out.printf("evaluated %d, flagged %d, detection rate %.4f, false positive rate %.4f -> %s%n", result.evaluated, result.flagged(), result.detectionRate(), result.falsePositiveRate(), args[2]);
    }

    /** SHA-256 over every file that influences the result. samples/rules/check_rules.py computes the same value. */
    private static String fingerprint(Path configs) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (Stream<Path> catalogue = Files.list(configs.resolve("rules/catalogue"))) {
            List<Path> files = Stream.concat(catalogue.sorted(), Stream.of("rules/rule-set.yaml", "rules/lifecycle.yaml", "rules/reference-sample.yaml", "rules/simulation.yaml", "features/windows.yaml")
                    .map(configs::resolve)).toList();
            for (Path file : files) {
                digest.update(file.getFileName().toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(file));
            }
        }
        return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
    }
}
