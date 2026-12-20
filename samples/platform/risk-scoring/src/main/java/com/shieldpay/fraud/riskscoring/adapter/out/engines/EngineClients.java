package com.shieldpay.fraud.riskscoring.adapter.out.engines;

import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.riskscoring.application.Engines;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsRequest;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.AnomalyDetectionServiceGrpc;
import com.shieldpay.fraud.services.v1.EvaluateRequest;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.GraphAnalysisServiceGrpc;
import com.shieldpay.fraud.services.v1.RuleEngineServiceGrpc;
import com.shieldpay.fraud.services.v1.ScoreRequest;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import io.grpc.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;

public final class EngineClients implements Engines {

    private final GuardedCall<EvaluateRequest, EvaluateResponse> rules;
    private final GuardedCall<ScoreRequest, ScoreResponse> ml;
    private final GuardedCall<AnalyseRelationshipsRequest, AnalyseRelationshipsResponse> graph;

    public EngineClients(Channel ruleEngine, Channel anomalyDetection, Channel graphAnalysis, ServicePolicies policies, MeterRegistry metrics) {
        this.rules = new GuardedCall<>(ruleEngine, RuleEngineServiceGrpc.getEvaluateMethod(), policies, metrics);
        this.ml = new GuardedCall<>(anomalyDetection, AnomalyDetectionServiceGrpc.getScoreMethod(), policies, metrics);
        this.graph = new GuardedCall<>(graphAnalysis, GraphAnalysisServiceGrpc.getAnalyseRelationshipsMethod(), policies, metrics);
    }

    @Override
    public Optional<EvaluateResponse> rules(EnrichedTransaction tx) {
        return rules.call(EvaluateRequest.newBuilder().setTransaction(tx).build());
    }

    @Override
    public Optional<ScoreResponse> ml(EnrichedTransaction tx) {
        return ml.call(ScoreRequest.newBuilder().setTransaction(tx).build());
    }

    @Override
    public Optional<AnalyseRelationshipsResponse> graph(EnrichedTransaction tx) {
        return graph.call(AnalyseRelationshipsRequest.newBuilder().setTransaction(tx).build());
    }
}
