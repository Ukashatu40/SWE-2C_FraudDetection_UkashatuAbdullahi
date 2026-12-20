package com.shieldpay.fraud.anomaly.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.FeatureContribution;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.events.v1.ModelScore;
import com.shieldpay.fraud.features.FeatureReader;
import com.shieldpay.fraud.ml.Deployment;
import com.shieldpay.fraud.ml.FeatureAssembler;
import com.shieldpay.fraud.ml.ModelScorer;
import com.shieldpay.fraud.ml.ModelScorer.Prediction;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * The use case of this service: score a transaction with the model that is responsible for its card. Challengers get
 * the same input after the answer was sent, so they can neither change nor delay a decision.
 */
public final class ScoreTransaction {

    /** The caller runs {@code shadowWork} after it has sent the answer. */
    public record Result(int score, List<ModelScore> modelScores, List<FeatureContribution> contributions, List<String> unavailable, long nanos, Runnable shadowWork) {}

    private static final int TOP = 5; // p.13

    private final Deployment deployment;
    private final Map<String, ModelScorer> scorers;
    private final FeatureAssembler assembler;
    private final FeatureReader features;
    private final DriftMonitor drift;
    private final ScoreObserver observer;
    private final Executor shadowExecutor;

    /** {@code shadowExecutor} must be bounded and must reject work it has no room for. */
    public ScoreTransaction(Deployment deployment, Map<String, ModelScorer> scorers, FeatureAssembler assembler, FeatureReader features, DriftMonitor drift, ScoreObserver observer, Executor shadowExecutor) {
        this.deployment = deployment;
        this.scorers = Map.copyOf(scorers);
        this.assembler = assembler;
        this.features = features;
        this.drift = drift;
        this.observer = observer;
        this.shadowExecutor = shadowExecutor;
    }

    public Result score(EnrichedTransaction tx) {
        FeatureReader.Features read = features.recordAndRead(tx, assembler.storeFeatures());
        long start = System.nanoTime();
        FeatureAssembler.Input input = assembler.assemble(tx, read.values(), read.unavailable());
        ModelScorer scorer = scorers.get(deployment.deciding(tx.getCore().getCardNumberHash()));
        Prediction p = scorer.score(input);
        List<FeatureContribution> contributions = scorer.explain(p, TOP);
        long nanos = System.nanoTime() - start;
        String version = scorer.model().version();
        observer.scored(version, false, p.combined().probability(), nanos);
        if (input.unavailable().isEmpty()) {
            drift.add(version, tx.getCore().getReceivedAt().getSeconds(), p);
        } else {
            observer.degraded(); // defaults would look like drift
        }
        return new Result(p.score(), scorer.modelScores(p, ModelRole.MODEL_ROLE_CHAMPION), contributions, input.unavailable(), nanos, () -> startShadow(input));
    }

    /** Under load shadow work is dropped, never a decision. */
    private void startShadow(FeatureAssembler.Input input) {
        for (String version : deployment.challengers()) {
            try {
                shadowExecutor.execute(() -> {
                    long start = System.nanoTime();
                    Prediction p = scorers.get(version).score(input);
                    observer.scored(version, true, p.combined().probability(), System.nanoTime() - start);
                });
            } catch (RejectedExecutionException e) {
                observer.shadowDropped();
            }
        }
    }
}
