package com.shieldpay.fraud.riskscoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.risk.Decider;
import com.shieldpay.fraud.risk.RiskPolicy;
import com.shieldpay.fraud.riskscoring.adapter.in.grpc.RiskScoringGrpcService;
import com.shieldpay.fraud.riskscoring.adapter.out.metrics.MicrometerDecisionObserver;
import com.shieldpay.fraud.riskscoring.application.ComputeScore;
import com.shieldpay.fraud.riskscoring.application.Engines;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.ComputeScoreRequest;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.RiskScoringServiceGrpc;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ComputeScoreTest {

    private static final EnrichedTransaction TX = EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId("t-1").setCardNumberHash("c-1").setMarket("IN")
            .setReceivedAt(Timestamp.newBuilder().setSeconds(1_798_448_400L))).build();

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile Supplier<Optional<EvaluateResponse>> rules = () -> Optional.of(EvaluateResponse.getDefaultInstance());
    private volatile Supplier<Optional<ScoreResponse>> ml = () -> Optional.of(ScoreResponse.newBuilder().setMlScore(900).build());
    private volatile Supplier<Optional<AnalyseRelationshipsResponse>> graph = () -> Optional.of(AnalyseRelationshipsResponse.getDefaultInstance());
    private Server server;
    private ManagedChannel channel;
    private RiskScoringServiceGrpc.RiskScoringServiceBlockingStub service;

    @BeforeEach
    void start() throws Exception {
        Engines engines = new Engines() {
            @Override
            public Optional<EvaluateResponse> rules(EnrichedTransaction tx) {
                return rules.get();
            }

            @Override
            public Optional<ScoreResponse> ml(EnrichedTransaction tx) {
                return ml.get();
            }

            @Override
            public Optional<AnalyseRelationshipsResponse> graph(EnrichedTransaction tx) {
                return graph.get();
            }
        };
        ComputeScore useCase = new ComputeScore(new Decider(RiskPolicy.load(Path.of(System.getProperty("repo.root"), "configs"))), engines, executor, new MicrometerDecisionObserver(metrics),
                Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC));
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).addService(new RiskScoringGrpcService(useCase)).build().start();
        channel = InProcessChannelBuilder.forName(name).build();
        service = RiskScoringServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
        executor.shutdownNow();
    }

    private RiskDecision compute(EnrichedTransaction tx) {
        return service.computeScore(ComputeScoreRequest.newBuilder().setTransaction(tx).build()).getDecision();
    }

    @Test
    void asksTheEnginesAtTheSameTimeAndDecides() {
        CountDownLatch all = new CountDownLatch(3);
        rules = () -> meet(all, Optional.of(EvaluateResponse.getDefaultInstance()));
        var answer = ml.get();
        ml = () -> meet(all, answer);
        graph = () -> meet(all, Optional.of(AnalyseRelationshipsResponse.getDefaultInstance()));
        RiskDecision d = compute(TX);
        assertThat(d.getAction()).isEqualTo(DecisionAction.DECISION_ACTION_AUTO_DECLINE);
        assertThat(d.getDegraded()).isFalse();
        assertThat(d.getHeader().getEventType()).isEqualTo("risk_decision_made");
        assertThat(d.getHeader().getCorrelationId()).isEqualTo("t-1");
        assertThat(d.getDecidedAt().getSeconds()).isEqualTo(Instant.parse("2026-12-20T10:00:00Z").getEpochSecond());
    }

    private static <T> T meet(CountDownLatch latch, T value) {
        latch.countDown();
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).as("the other engine is asked at the same time").isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return value;
    }

    @Test
    void aMissingOrBrokenEngineNeverStopsTheDecision() {
        ml = Optional::empty;
        assertThat(compute(TX).getDegradedComponentsList()).containsExactly("ml");
        ml = () -> {
            throw new IllegalStateException("bug");
        };
        assertThat(compute(TX).getDegradedComponentsList()).containsExactly("ml");
        rules = Optional::empty;
        assertThat(compute(TX).getAction()).isEqualTo(DecisionAction.DECISION_ACTION_STEP_UP_AUTH);
        assertThat(metrics.counter("decision_degraded_total", "reason", "ml").count()).isEqualTo(3);
        assertThat(metrics.counter("engine_errors_total").count()).isEqualTo(2);
    }

    @Test
    void rejectsAnIncompleteTransaction() {
        assertThatThrownBy(() -> compute(EnrichedTransaction.getDefaultInstance())).hasMessageContaining("INVALID_ARGUMENT");
    }
}
