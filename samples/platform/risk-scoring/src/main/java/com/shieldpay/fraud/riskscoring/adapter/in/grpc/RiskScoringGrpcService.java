package com.shieldpay.fraud.riskscoring.adapter.in.grpc;

import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.riskscoring.application.ComputeScore;
import com.shieldpay.fraud.services.v1.ComputeScoreRequest;
import com.shieldpay.fraud.services.v1.ComputeScoreResponse;
import com.shieldpay.fraud.services.v1.RiskScoringServiceGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/** Checks the request, calls the use case and maps its result to the contract. */
public final class RiskScoringGrpcService extends RiskScoringServiceGrpc.RiskScoringServiceImplBase {

    private final ComputeScore useCase;

    public RiskScoringGrpcService(ComputeScore useCase) {
        this.useCase = useCase;
    }

    @Override
    public void computeScore(ComputeScoreRequest request, StreamObserver<ComputeScoreResponse> observer) {
        TransactionCore core = request.getTransaction().getCore();
        if (core.getTransactionId().isEmpty() || core.getCardNumberHash().isEmpty() || !core.hasReceivedAt()) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription("transaction_id, card_number_hash and received_at are required").asRuntimeException());
            return;
        }
        observer.onNext(ComputeScoreResponse.newBuilder().setDecision(useCase.compute(request.getTransaction())).build());
        observer.onCompleted();
    }
}
