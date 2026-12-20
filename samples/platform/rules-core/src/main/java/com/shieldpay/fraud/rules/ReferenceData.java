package com.shieldpay.fraud.rules;

import com.shieldpay.fraud.features.Countries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Immutable copy of the reference lists the rules need. In production it is refreshed from fraud.reference.updates. */
public record ReferenceData(Countries countries, Map<String, Integer> countryRisk, Map<String, String> cardStatus, Set<String> merchants, Set<String> ips) {

    public static ReferenceData load(Path file) {
        try (var in = Files.newInputStream(file)) {
            JsonNode root = new YAMLMapper().readTree(in);
            Map<String, Countries.Place> places = new HashMap<>();
            Map<String, Integer> risk = new HashMap<>();
            for (var e : root.get("countries").properties()) {
                JsonNode c = e.getValue();
                places.put(e.getKey(), new Countries.Place(c.get("lat").asDouble(), c.get("lon").asDouble(), texts(c.path("neighbours"))));
                risk.put(e.getKey(), c.get("risk").asInt());
            }
            Map<String, String> cards = new HashMap<>();
            for (var e : root.path("card_status").properties()) {
                cards.put(e.getKey(), e.getValue().asString());
            }
            return new ReferenceData(new Countries(Map.copyOf(places)), Map.copyOf(risk), Map.copyOf(cards), texts(root.path("listed_merchants")), texts(root.path("listed_ips")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Set<String> texts(JsonNode array) {
        Set<String> result = new HashSet<>();
        array.forEach(n -> result.add(n.asString()));
        return Set.copyOf(result);
    }
}
