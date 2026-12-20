package com.shieldpay.fraud.graph.neo4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The Cypher files of configs/graph, by file name. Documents, checks and services use the same text. */
final class CypherFiles {

    private final Map<String, String> files = new HashMap<>();

    CypherFiles(Path configs) {
        for (String directory : List.of("queries", "templates", "updates")) {
            try (Stream<Path> list = Files.list(configs.resolve("graph").resolve(directory))) {
                for (Path file : list.filter(f -> f.toString().endsWith(".cypher")).toList()) {
                    files.put(file.getFileName().toString().replace(".cypher", ""), statement(file));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    String get(String name) {
        String text = files.get(name);
        if (text == null) {
            throw new IllegalArgumentException("no file configs/graph/*/" + name + ".cypher");
        }
        return text;
    }

    /** Statements of a file that contains several, separated by semicolons. */
    static List<String> statements(Path file) throws IOException {
        return Stream.of(statement(file).split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static String statement(Path file) throws IOException {
        return Files.readAllLines(file).stream().filter(l -> !l.strip().startsWith("//")).collect(Collectors.joining("\n")).strip();
    }
}
