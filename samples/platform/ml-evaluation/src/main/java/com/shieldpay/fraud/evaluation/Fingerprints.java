package com.shieldpay.fraud.evaluation;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/** SHA-256 over the files that influence a study. The design checks compute the same value and find an old report. */
final class Fingerprints {

    private Fingerprints() {}

    static String of(List<Path> files) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (Path file : files) {
            digest.update(file.getFileName().toString().getBytes(StandardCharsets.UTF_8));
            digest.update(Files.readAllBytes(file));
        }
        return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
    }

    static List<Path> sorted(Path directory) throws Exception {
        try (Stream<Path> files = Files.list(directory)) {
            return files.sorted().toList();
        }
    }

    /** The policy and the queries that the replay runs. */
    static String graph(Path configs) throws Exception {
        return of(graphFiles(configs));
    }

    static List<Path> graphFiles(Path configs) throws Exception {
        List<Path> files = new ArrayList<>(List.of(configs.resolve("graph/policy.yaml")));
        for (String name : List.of("lookup", "project", "louvain", "communities", "community-members", "centrality")) {
            files.add(configs.resolve("graph/queries/" + name + ".cypher"));
        }
        files.addAll(sorted(configs.resolve("graph/templates")));
        for (String name : List.of("identities", "labels", "transactions")) {
            files.add(configs.resolve("graph/updates/" + name + ".cypher"));
        }
        return files;
    }
}
