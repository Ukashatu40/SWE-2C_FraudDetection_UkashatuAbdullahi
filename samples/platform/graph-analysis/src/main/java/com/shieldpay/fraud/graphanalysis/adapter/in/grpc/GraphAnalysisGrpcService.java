package com.shieldpay.fraud.graphanalysis.adapter.in.grpc;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.graph.GraphScorer.Findings;
import com.shieldpay.fraud.graphanalysis.application.AnalyseRelationships;
import com.shieldpay.fraud.observe.SpanAttributes;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsRequest;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.GraphAnalysisServiceGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Checks the request, calls the use case and maps its result to the contract. */
public final class GraphAnalysisGrpcService extends GraphAnalysisServiceGrpc.GraphAnalysisServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(GraphAnalysisGrpcService.class);

    private final AnalyseRelationships useCase;
    private final Supplier<Optional<Instant>> asOf;

    public GraphAnalysisGrpcService(AnalyseRelationships useCase, Supplier<Optional<Instant>> asOf) {
        this.useCase = useCase;
        this.asOf = asOf;
    }

    @Override
    public void analyseRelationships(AnalyseRelationshipsRequest request, StreamObserver<AnalyseRelationshipsResponse> observer) {
        TransactionCore core = request.getTransaction().getCore();
        if (core.getTransactionId().isEmpty() || core.getCardNumberHash().isEmpty() || !core.hasReceivedAt()) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription("transaction_id, card_number_hash and received_at are required").asRuntimeException());
            return;
        }
        AnalyseRelationships.Result result;
        try {
            result = useCase.analyse(request.getTransaction());
        } catch (RuntimeException e) {
            LOG.warn("the graph did not answer: {}", e.toString());
            observer.onError(Status.UNAVAILABLE.withDescription("the graph did not answer").asRuntimeException());
            return;
        }
        Findings f = result.findings();
        SpanAttributes.set(SpanAttributes.GRAPH_PATTERNS, f.matches().stream().map(m -> m.getTemplateId()).toList());
        AnalyseRelationshipsResponse.Builder response = AnalyseRelationshipsResponse.newBuilder().setGraphScore(f.score()).setCommunityId(f.communityId()).setCommunitySuspicionScore(f.communitySuspicion())
                .setCentralityRank(f.centralityRank()).setNewConnections7D(f.newConnections()).addAllTopologyMatches(f.matches()).addAllRelationships(f.relationships()).setDegraded(result.degraded()).setCardUsedByFraudsterBefore(f.usedByFraudsterBefore());
        f.hopsToFraud().ifPresent(response::setHopsToKnownFraud);
        asOf.get().ifPresent(t -> response.setGraphAsOf(Timestamp.newBuilder().setSeconds(t.getEpochSecond()).setNanos(t.getNano())));
        observer.onNext(response.build());
        observer.onCompleted();
    }
}
