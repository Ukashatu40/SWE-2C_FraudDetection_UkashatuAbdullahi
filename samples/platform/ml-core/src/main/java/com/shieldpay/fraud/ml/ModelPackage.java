package com.shieldpay.fraud.ml;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** One version in the model registry: metadata, model files and everything that is needed to use them. */
public record ModelPackage(Path directory, String id, String version, String approver, float[] defaults, Map<String, String> types, Ensemble ensemble, Trees trees, Reference reference) {

    /** What the inputs and the scores looked like when the model was trained. The last share of a feature is for missing values. */
    public record Reference(double[][] edges, double[][] shares, double[] scoreEdges, double[] scoreCdf) {}

    /** Fails when the files were changed, or when the model was trained with another feature list. */
    public static ModelPackage load(Path directory, List<String> features) {
        try {
            JsonNode root = new ObjectMapper().readTree(Files.readString(directory.resolve("model.json")));
            List<String> trainedOn = StreamSupport.stream(root.get("features").spliterator(), false).map(JsonNode::asString).toList();
            if (!trainedOn.equals(features)) {
                throw new IllegalArgumentException("model " + directory.getFileName() + " was trained with another feature list");
            }
            for (JsonNode m : root.get("models")) {
                Path file = directory.resolve(m.get("file").asString());
                if (!sha256(file).equals(m.get("sha256").asString())) {
                    throw new IllegalArgumentException(file + " is not the file that was registered");
                }
            }
            float[] defaults = new float[features.size()];
            for (int i = 0; i < defaults.length; i++) {
                defaults[i] = (float) root.get("defaults").get(features.get(i)).asDouble();
            }
            JsonNode supervised = root.at("/models/supervised");
            JsonNode unsupervised = root.at("/models/unsupervised");
            JsonNode e = root.get("ensemble");
            Ensemble ensemble = new Ensemble(e.get("strategy").asString(), e.at("/stacking/supervised").asDouble(), e.at("/stacking/unsupervised").asDouble(), e.at("/stacking/intercept").asDouble(),
                    e.at("/weights/supervised").asDouble(), e.at("/weights/unsupervised").asDouble(), doubles(supervised.get("calibration")), doubles(unsupervised.get("calibration")),
                    e.at("/novelty/unsupervised_above").asDouble(), e.at("/novelty/floor").asDouble());
            JsonNode bins = root.at("/reference/features");
            double[][] edges = new double[bins.size()][];
            double[][] shares = new double[bins.size()][];
            for (int i = 0; i < edges.length; i++) {
                edges[i] = doubles(bins.get(i).get("edges"));
                shares[i] = doubles(bins.get(i).get("shares"));
            }
            Trees trees = new Trees(new ObjectMapper().readTree(Files.readString(directory.resolve("trees.json"))), features.size());
            JsonNode approver = root.at("/approval/approver");
            return new ModelPackage(directory, root.get("model_id").asString(), root.get("version").asString(), approver.isNull() ? null : approver.asString(), defaults,
                    Map.of("supervised", supervised.get("type").asString(), "unsupervised", unsupervised.get("type").asString()), ensemble, trees,
                    new Reference(edges, shares, doubles(root.at("/reference/score_logit_edges")), doubles(root.at("/reference/score_cdf"))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double[] doubles(JsonNode array) {
        double[] result = new double[array.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = array.get(i).asDouble();
        }
        return result;
    }
}
