package com.shieldpay.fraud.ml;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Runs the examples that came with a model. Proves that it answers as in training, and warms up the code on the way. */
public final class SelfTest {

    private record Example(FeatureAssembler.Input input, double probability) {}

    private SelfTest() {}

    public static void run(ModelScorer scorer, int calls) {
        List<Example> examples = new ArrayList<>();
        try {
            for (JsonNode n : new ObjectMapper().readTree(Files.readString(scorer.model().directory().resolve("samples.json")))) {
                float[] x = new float[n.get("input").size()];
                for (int i = 0; i < x.length; i++) {
                    x[i] = n.get("input").get(i).isNull() ? Float.NaN : (float) n.get("input").get(i).asDouble();
                }
                examples.add(new Example(new FeatureAssembler.Input(x, List.of()), n.get("probability").asDouble()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (int i = 0; i < Math.max(calls, examples.size()); i++) {
            Example example = examples.get(i % examples.size());
            ModelScorer.Prediction p = scorer.score(example.input);
            scorer.explain(p, 5);
            if (Math.abs(p.combined().probability() - example.probability) > 1e-3) {
                throw new IllegalStateException("model " + scorer.model().version() + " answers " + p.combined().probability() + ", in training it was " + example.probability);
            }
        }
    }
}
