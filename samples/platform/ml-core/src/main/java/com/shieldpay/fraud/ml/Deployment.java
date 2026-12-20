package com.shieldpay.fraud.ml;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** configs/ml/deployment.yaml: which version decides for a card, and which versions run in shadow. */
public record Deployment(String champion, String canary, int canaryPercent, List<String> challengers, boolean requireApproval) {

    public Deployment {
        if (challengers.contains(champion) || champion.equals(canary) || canaryPercent < 0 || canaryPercent > 100) {
            throw new IllegalArgumentException("a version can have one role only, and the canary share is a percentage");
        }
    }

    public static Deployment load(Path configs) {
        try {
            JsonNode root = new YAMLMapper().readTree(Files.readString(configs.resolve("ml/deployment.yaml")));
            List<String> challengers = new ArrayList<>();
            root.get("challengers").forEach(n -> challengers.add(n.asString()));
            JsonNode canary = root.at("/canary/version");
            return new Deployment(root.get("champion").asString(), canary.isNull() ? null : canary.asString(), root.at("/canary/percent").asInt(), List.copyOf(challengers), root.get("require_approval").asBoolean());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Set<String> versions() {
        Set<String> all = new LinkedHashSet<>(List.of(champion));
        if (canary != null) {
            all.add(canary);
        }
        all.addAll(challengers);
        return all;
    }

    /** A card always gets the same model, on every pod, so a customer does not see two behaviours. */
    public String deciding(String card) {
        if (canary == null) {
            return champion;
        }
        CRC32 crc = new CRC32();
        crc.update((canary + "|" + card).getBytes(StandardCharsets.UTF_8));
        return crc.getValue() % 100 < canaryPercent ? canary : champion;
    }
}
