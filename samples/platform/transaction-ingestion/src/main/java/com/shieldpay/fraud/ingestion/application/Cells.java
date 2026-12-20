package com.shieldpay.fraud.ingestion.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Which markets an installation may handle: the jurisdictions of configs/security/data-protection.yaml. */
public final class Cells {

    private Cells() {}

    public static Set<String> markets(Path configs, String cell) {
        try {
            JsonNode jurisdiction = new YAMLMapper().readTree(Files.readString(configs.resolve("security/data-protection.yaml"))).get("jurisdictions").get(cell);
            if (jurisdiction == null) {
                throw new IllegalArgumentException("unknown cell " + cell);
            }
            Set<String> markets = new TreeSet<>();
            jurisdiction.get("markets").forEach(m -> markets.add(m.asString()));
            return markets;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
