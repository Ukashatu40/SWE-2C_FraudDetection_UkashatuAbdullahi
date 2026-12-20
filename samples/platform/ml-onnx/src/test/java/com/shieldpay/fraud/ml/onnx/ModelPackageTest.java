package com.shieldpay.fraud.ml.onnx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.features.Countries;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.ml.Deployment;
import com.shieldpay.fraud.ml.DriftWindow;
import com.shieldpay.fraud.ml.FeatureAssembler;
import com.shieldpay.fraud.ml.ModelPackage;
import com.shieldpay.fraud.ml.ModelRunner.Raw;
import com.shieldpay.fraud.ml.ModelScorer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The registered models, run by the code of production, must give the answers they gave in training. */
class ModelPackageTest {

    private static final Path ROOT = Path.of(System.getProperty("repo.root"));
    private static final Path MODELS = ROOT.resolve("samples/platform/models");
    private static final FeatureAssembler ASSEMBLER = FeatureAssembler.load(ROOT.resolve("configs"), FeatureRegistry.load(ROOT.resolve("configs/features/windows.yaml")), new Countries(Map.of()));

    static Stream<Path> packages() throws Exception {
        return Files.list(MODELS).filter(Files::isDirectory).sorted();
    }

    private static float[] input(JsonNode sample) {
        float[] x = new float[sample.get("input").size()];
        for (int i = 0; i < x.length; i++) {
            JsonNode v = sample.get("input").get(i);
            x[i] = v.isNull() ? Float.NaN : (float) v.asDouble();
        }
        return x;
    }

    @ParameterizedTest
    @MethodSource("packages")
    void answersAsInTraining(Path directory) throws Exception {
        ModelPackage model = ModelPackage.load(directory, ASSEMBLER.names());
        JsonNode samples = new ObjectMapper().readTree(Files.readString(directory.resolve("samples.json")));
        assertThat(samples.size()).isEqualTo(100);
        try (OnnxRunner runner = new OnnxRunner(directory)) {
            for (JsonNode sample : samples) {
                float[] x = input(sample);
                Raw raw = runner.run(x);
                double probability = sample.get("probability").asDouble();
                assertThat(model.ensemble().combine(raw).probability()).isCloseTo(probability, within(1e-4));
                assertThat(raw.unsupervised()).isCloseTo(sample.get("unsupervised_raw").asDouble(), within(1e-4));
                assertThat(model.trees().rawScore(x)).isCloseTo(sample.get("supervised_raw").asDouble(), within(1e-6));
                double[] shap = model.trees().shap(x);
                double sum = model.trees().base();
                for (int i = 0; i < shap.length; i++) {
                    assertThat(shap[i]).as("SHAP value of " + ASSEMBLER.names().get(i) + " as calculated by LightGBM").isCloseTo(sample.get("shap").get(i).asDouble(), within(1e-5));
                    sum += shap[i];
                }
                assertThat(sum).as("SHAP values add up to the score").isCloseTo(sample.get("supervised_raw").asDouble(), within(1e-6));
            }
        }
    }

    @Test
    void usesPopulationDefaultsForWhatCouldNotBeRead() throws Exception {
        Path directory = packages().findFirst().orElseThrow();
        ModelPackage model = ModelPackage.load(directory, ASSEMBLER.names());
        try (ModelScorer scorer = new ModelScorer(model, new OnnxRunner(directory), ASSEMBLER.names())) {
            FeatureAssembler.Input input = ASSEMBLER.assemble(EnrichedTransaction.getDefaultInstance(), Map.of(), Set.of("txn_count_10m"));
            assertThat(input.unavailable()).contains("txn_count_10m", "amount_inr", "avg_amount_90d").doesNotContain("txn_count_5m", "device_match_score");
            ModelScorer.Prediction p = scorer.score(input);
            int count10 = ASSEMBLER.names().indexOf("txn_count_10m");
            assertThat(p.input()[count10]).isEqualTo(model.defaults()[count10]);
            assertThat(p.input()[ASSEMBLER.names().indexOf("txn_count_5m")]).as("no value is not the same as not readable").isNaN();
            assertThat(scorer.explain(p, 5)).hasSize(5);
            assertThat(scorer.modelScores(p, ModelRole.MODEL_ROLE_CHAMPION)).extracting("modelType").containsExactly("ensemble", "gradient_boosted_trees", "isolation_forest");
        }
    }

    @Test
    void aStrangeTransactionGetsAStepUpAndNothingMore() throws Exception {
        ModelPackage model = ModelPackage.load(packages().findFirst().orElseThrow(), ASSEMBLER.names());
        var strange = model.ensemble().combine(new Raw(-8, model.ensemble().noveltyAbove() + 0.01));
        assertThat(strange.novel()).isTrue();
        assertThat(strange.probability()).isEqualTo(0.25);
        assertThat(strange.beforeNovelty()).isLessThan(0.01);
        assertThat(model.ensemble().combine(new Raw(8, 1)).probability()).as("the floor never lowers a score").isGreaterThan(0.9);
    }

    @Test
    void refusesAChangedFile(@TempDir Path copy) throws Exception {
        Path original = packages().findFirst().orElseThrow();
        for (String f : List.of("model.json", "supervised.onnx", "unsupervised.onnx", "trees.json")) {
            Files.copy(original.resolve(f), copy.resolve(f));
        }
        assertThat(ModelPackage.load(copy, ASSEMBLER.names()).version()).isNotEmpty();
        Files.write(copy.resolve("supervised.onnx"), new byte[] {1}, java.nio.file.StandardOpenOption.APPEND);
        assertThatThrownBy(() -> ModelPackage.load(copy, ASSEMBLER.names())).hasMessageContaining("not the file that was registered");
        assertThatThrownBy(() -> ModelPackage.load(original, ASSEMBLER.names().reversed())).hasMessageContaining("another feature list");
    }

    @Test
    void canaryIsStableAndHasTheRightSize() {
        Deployment d = new Deployment("1", "2", 5, List.of("3"), false);
        long canary = IntStream.range(0, 100_000).filter(i -> d.deciding("card-" + i).equals("2")).count();
        assertThat(canary).isBetween(4_700L, 5_300L);
        assertThat(d.deciding("card-7")).isEqualTo(d.deciding("card-7"));
        assertThat(new Deployment("1", null, 5, List.of(), false).deciding("card-7")).isEqualTo("1");
        assertThatThrownBy(() -> new Deployment("1", null, 5, List.of("1"), false)).hasMessageContaining("one role");
    }

    @Test
    void driftIsZeroForTrainingDataAndLargeAfterAShift() {
        double[][] edges = {{1, 2, 3}};
        ModelPackage.Reference reference = new ModelPackage.Reference(edges, new double[][] {{0.25, 0.25, 0.25, 0.25, 0}}, new double[] {-1, 0, 1}, new double[] {0.25, 0.5, 0.75});
        DriftWindow same = new DriftWindow(reference, Duration.ofHours(24));
        double[] logits = {-2, -0.5, 0.5, 2};
        for (int i = 0; i < 4000; i++) {
            same.add(i * 10L, new float[] {i % 4 + 0.5f}, 1 / (1 + Math.exp(-logits[i % 4])));
        }
        assertThat(same.compare().transactions()).isEqualTo(4000);
        assertThat(same.compare().psi()[0]).isLessThan(0.001);
        assertThat(same.compare().ks()).isLessThan(0.001);
        // 0.25, 0.25, 0.25, 0.25 becomes 0, 0, 0.5, 0.5: 2 * (0.0001 - 0.25) * ln(0.0001 / 0.25) + 2 * 0.25 * ln 2
        DriftWindow shifted = new DriftWindow(reference, Duration.ofHours(24));
        for (int i = 0; i < 4000; i++) {
            shifted.add(0, new float[] {i % 2 + 2.5f}, 1 / (1 + Math.exp(-logits[i % 2 + 2])));
        }
        assertThat(shifted.compare().psi()[0]).isCloseTo(2 * 0.2499 * Math.log(2500) + 0.5 * Math.log(2), within(1e-9));
        assertThat(shifted.compare().ks()).isCloseTo(0.5, within(1e-9));
        shifted.add(3600 * 30, new float[] {0.5f}, 0.1);
        assertThat(shifted.compare().transactions()).as("older hours leave the window").isEqualTo(1);
    }
}
