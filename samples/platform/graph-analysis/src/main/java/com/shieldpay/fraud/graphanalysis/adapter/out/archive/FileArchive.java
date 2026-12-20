package com.shieldpay.fraud.graphanalysis.adapter.out.archive;

import com.shieldpay.fraud.graph.GraphMaintenance.Edge;
import com.shieldpay.fraud.graphanalysis.application.GraphUpkeep;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import tools.jackson.databind.ObjectMapper;

/** One compressed JSON Lines file per batch. In production the directory is an object storage bucket. */
public final class FileArchive implements GraphUpkeep.Archive {

    private final Path directory;
    private final ObjectMapper json = new ObjectMapper();

    public FileArchive(Path directory) {
        this.directory = directory;
    }

    @Override
    public void accept(List<Edge> edges) {
        try {
            Files.createDirectories(directory);
            String name = edges.getFirst().type().toLowerCase() + "-" + UUID.randomUUID() + ".jsonl.gz";
            Path unfinished = directory.resolve(name + ".part");
            try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(unfinished))) {
                for (Edge e : edges) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("from", e.fromType() + ":" + e.fromRef());
                    row.put("type", e.type());
                    row.put("to", e.toType() + ":" + e.toRef());
                    Map<String, String> properties = new LinkedHashMap<>();
                    e.properties().forEach((k, v) -> properties.put(k, String.valueOf(v)));
                    row.put("properties", properties);
                    out.write((json.writeValueAsString(row) + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            Files.move(unfinished, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
