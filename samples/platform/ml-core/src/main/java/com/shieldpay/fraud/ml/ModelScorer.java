package com.shieldpay.fraud.ml;

import com.shieldpay.fraud.events.v1.FeatureContribution;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.events.v1.ModelScore;
import com.shieldpay.fraud.ml.FeatureAssembler.Input;
import com.shieldpay.fraud.ml.ModelRunner.Raw;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Scores with one model package and explains the score. Thread-safe. */
public final class ModelScorer implements AutoCloseable {

    /** {@code input} is what the model saw, after defaults were filled in. {@code score} is 0 to 1000. */
    public record Prediction(int score, Ensemble.Combined combined, float[] input) {}

    public static final String NOVELTY = "unusual_transaction";

    private final ModelPackage model;
    private final ModelRunner runner;
    private final List<String> features;

    public ModelScorer(ModelPackage model, ModelRunner runner, List<String> features) {
        this.model = model;
        this.runner = runner;
        this.features = features;
    }

    public ModelPackage model() {
        return model;
    }

    /** A feature that could not be read is replaced by the population median of the training data (p.25). */
    public Prediction score(Input input) {
        float[] x = input.values().clone();
        for (String lost : input.unavailable()) {
            int i = features.indexOf(lost);
            x[i] = model.defaults()[i];
        }
        Raw raw = runner.run(x);
        Ensemble.Combined combined = model.ensemble().combine(raw);
        return new Prediction((int) Math.round(1000 * combined.probability()), combined, x);
    }

    public List<ModelScore> modelScores(Prediction p, ModelRole role) {
        ModelScore.Builder b = ModelScore.newBuilder().setModelVersion(model.version()).setRole(role);
        return List.of(b.setModelId(model.id()).setModelType("ensemble").setScore((float) p.combined().probability()).build(),
                b.setModelId(model.id() + "/supervised").setModelType(model.types().get("supervised")).setScore((float) p.combined().supervised()).build(),
                b.setModelId(model.id() + "/unsupervised").setModelType(model.types().get("unsupervised")).setScore((float) p.combined().unsupervised()).build());
    }

    /**
     * The features that moved the score most. SHAP explains the supervised model, which carries almost all of the weight.
     * When the isolation forest raised the score, that is listed first.
     */
    public List<FeatureContribution> explain(Prediction p, int top) {
        double[] shap = model.trees().shap(p.input());
        List<FeatureContribution> result = new ArrayList<>();
        Ensemble.Combined c = p.combined();
        if (c.novel() && c.probability() > c.beforeNovelty()) {
            result.add(FeatureContribution.newBuilder().setFeatureName(NOVELTY).setFeatureValue("true").setContribution(Ensemble.logit(c.probability()) - Ensemble.logit(c.beforeNovelty())).build());
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < shap.length; i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingDouble((Integer i) -> -Math.abs(shap[i])));
        for (int i : order.subList(0, top - result.size())) {
            float v = p.input()[i];
            result.add(FeatureContribution.newBuilder().setFeatureName(features.get(i)).setFeatureValue(Float.isNaN(v) ? "none" : Float.toString(v))
                    .setContribution(shap[i] * model.ensemble().stackSupervised()).build());
        }
        return result;
    }

    @Override
    public void close() {
        runner.close();
    }
}
