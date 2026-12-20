package com.shieldpay.fraud.ingestion.adapter.out.grpc;

import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.ingestion.application.Scoring;
import com.shieldpay.fraud.services.v1.ComputeScoreRequest;
import com.shieldpay.fraud.services.v1.ComputeScoreResponse;
import com.shieldpay.fraud.services.v1.RiskScoringServiceGrpc;
import io.grpc.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;

public final class ScoringClient implements Scoring {

    private final GuardedCall<ComputeScoreRequest, ComputeScoreResponse> call;

    public ScoringClient(Channel channel, ServicePolicies policies, MeterRegistry metrics) {
        this.call = new GuardedCall<>(channel, RiskScoringServiceGrpc.getComputeScoreMethod(), policies, metrics);
    }

    @Override
    public Optional<RiskDecision> decide(EnrichedTransaction tx) {
        return call.call(ComputeScoreRequest.newBuilder().setTransaction(tx).build()).map(ComputeScoreResponse::getDecision);
    }
}
