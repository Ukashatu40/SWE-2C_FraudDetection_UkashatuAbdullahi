package com.shieldpay.fraud.riskscoring.application;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.Engine;
import com.shieldpay.fraud.events.v1.EventHeader;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.risk.Decider;
import com.shieldpay.fraud.risk.Signals;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * The use case of this service: ask all engines at the same time, then decide (ADR-004). An engine that fails or is
 * late never stops the decision. Holds no state of its own, so the service scales by adding pods.
 */
public final class ComputeScore {

    private final Decider decider;
    private final Engines engines;
    private final Executor executor;
    private final DecisionObserver observer;
    private final Clock clock;

    public ComputeScore(Decider decider, Engines engines, Executor executor, DecisionObserver observer, Clock clock) {
        this.decider = decider;
        this.engines = engines;
        this.executor = executor;
        this.observer = observer;
        this.clock = clock;
    }

    public RiskDecision compute(EnrichedTransaction tx) {
        long start = System.nanoTime();
        var rules = ask(Engine.ENGINE_RULES, tx, engines::rules);
        var ml = ask(Engine.ENGINE_ML, tx, engines::ml);
        var graph = ask(Engine.ENGINE_GRAPH, tx, engines::graph);
        // Every call has its own deadline, so these waits are bounded.
        RiskDecision.Builder decision = decider.decide(tx, new Signals(rules.join(), ml.join(), graph.join()));
        Instant now = clock.instant();
        Timestamp decidedAt = Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()).build();
        RiskDecision result = decision.setDecidedAt(decidedAt).setDecisionLatencyMicros((int) ((System.nanoTime() - start) / 1000))
                .setHeader(EventHeader.newBuilder().setEventId(UUID.randomUUID().toString()).setEventType("risk_decision_made").setOccurredAt(decidedAt).setProducer("risk-scoring")
                        .setCorrelationId(tx.getCore().getTransactionId()).setMarket(tx.getCore().getMarket())).build();
        observer.decided(result);
        return result;
    }

    private <T> CompletableFuture<Optional<T>> ask(Engine engine, EnrichedTransaction tx, Function<EnrichedTransaction, Optional<T>> call) {
        if (!decider.policy().enabled().contains(engine)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return CompletableFuture.supplyAsync(() -> call.apply(tx), executor).exceptionally(error -> {
            observer.engineError(error);
            return Optional.empty();
        });
    }
}
