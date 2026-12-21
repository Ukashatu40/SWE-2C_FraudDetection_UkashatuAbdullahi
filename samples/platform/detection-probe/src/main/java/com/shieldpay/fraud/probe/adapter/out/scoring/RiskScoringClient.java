package com.shieldpay.fraud.probe.adapter.out.scoring;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.probe.application.Decisions;
import com.shieldpay.fraud.services.v1.ComputeScoreRequest;
import com.shieldpay.fraud.services.v1.RiskScoringServiceGrpc;
import io.grpc.Channel;
import io.grpc.StatusRuntimeException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asks with more patience than transaction-ingestion and without a circuit breaker. The probe measures detection; latency
 * and errors have their own alerts. The engines behind risk-scoring keep their real deadlines, so a slow engine is still seen.
 */
public final class RiskScoringClient implements Decisions {

    private static final Logger LOG = LoggerFactory.getLogger(RiskScoringClient.class);
    private static final long DEADLINE_S = 2;

    private final RiskScoringServiceGrpc.RiskScoringServiceBlockingStub stub;

    public RiskScoringClient(Channel channel) {
        this.stub = RiskScoringServiceGrpc.newBlockingStub(channel).withWaitForReady();
    }

    @Override
    public Optional<DecisionAction> decide(EnrichedTransaction payment) {
        try {
            return Optional.of(stub.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS).computeScore(ComputeScoreRequest.newBuilder().setTransaction(payment).build()).getDecision().getAction());
        } catch (StatusRuntimeException e) {
            LOG.warn("no decision: {}", e.getStatus());
            return Optional.empty();
        }
    }
}
