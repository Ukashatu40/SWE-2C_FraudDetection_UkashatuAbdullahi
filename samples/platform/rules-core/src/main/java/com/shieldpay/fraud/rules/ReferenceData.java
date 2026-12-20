package com.shieldpay.fraud.rules;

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
public record ReferenceData(Map<String, Country> countries, Map<String, String> cardStatus, Set<String> merchants, Set<String> ips) {

    public record Country(double latitude, double longitude, int risk, Set<String> neighbours) {}

    public static ReferenceData load(Path file) {
        try (var in = Files.newInputStream(file)) {
            JsonNode root = new YAMLMapper().readTree(in);
            Map<String, Country> countries = new HashMap<>();
            for (var e : root.get("countries").properties()) {
                JsonNode c = e.getValue();
                countries.put(e.getKey(), new Country(c.get("lat").asDouble(), c.get("lon").asDouble(), c.get("risk").asInt(), texts(c.path("neighbours"))));
            }
            Map<String, String> cards = new HashMap<>();
            for (var e : root.path("card_status").properties()) {
                cards.put(e.getKey(), e.getValue().asString());
            }
            return new ReferenceData(Map.copyOf(countries), Map.copyOf(cards), texts(root.path("listed_merchants")), texts(root.path("listed_ips")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Great-circle distance between two country centroids in km, or null when a country is unknown. */
    Double distanceKm(String a, String b) {
        Country x = countries.get(a);
        Country y = countries.get(b);
        if (x == null || y == null) {
            return null;
        }
        if (a.equals(b) || x.neighbours().contains(b) || y.neighbours().contains(a)) {
            return 0.0;
        }
        double p1 = Math.toRadians(x.latitude());
        double p2 = Math.toRadians(y.latitude());
        double dp = p2 - p1;
        double dl = Math.toRadians(y.longitude() - x.longitude());
        double h = Math.pow(Math.sin(dp / 2), 2) + Math.cos(p1) * Math.cos(p2) * Math.pow(Math.sin(dl / 2), 2);
        return 2 * 6371 * Math.asin(Math.sqrt(h));
    }

    private static Set<String> texts(JsonNode array) {
        Set<String> result = new HashSet<>();
        array.forEach(n -> result.add(n.asString()));
        return Set.copyOf(result);
    }
}
