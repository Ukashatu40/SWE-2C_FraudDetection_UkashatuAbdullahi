package com.shieldpay.fraud.probe.adapter.out.scoring;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.observe.SpanAttributes;
import com.shieldpay.fraud.observe.TraceContext;
import com.shieldpay.fraud.probe.application.Decisions;
import com.shieldpay.fraud.probe.application.Decisions.Answer;
import com.shieldpay.fraud.services.v1.ComputeScoreRequest;
import com.shieldpay.fraud.services.v1.RiskScoringServiceGrpc;
import io.grpc.Channel;
import io.grpc.StatusRuntimeException;
import java.util.Map;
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
    public Optional<Answer> decide(String scenario, EnrichedTransaction payment) {
        // A trace of its own per payment, marked as a probe: the tail sampler keeps it, and it is easy to tell from real payments.
        return TraceContext.inSpan("detection-probe", "probe " + scenario, Map.of(SpanAttributes.SCENARIO, scenario, SpanAttributes.TRANSACTION_ID, payment.getCore().getTransactionId()), () -> {
            try {
                RiskDecision d = stub.withDeadlineAfter(DEADLINE_S, TimeUnit.SECONDS).computeScore(ComputeScoreRequest.newBuilder().setTransaction(payment).build()).getDecision();
                return Optional.of(new Answer(d.getAction(), d.getDegraded()));
            } catch (StatusRuntimeException e) {
                LOG.atWarn().addKeyValue("fraud.scenario", scenario).log("no decision: {}", e.getStatus());
                return Optional.empty();
            }
        });
    }
}
