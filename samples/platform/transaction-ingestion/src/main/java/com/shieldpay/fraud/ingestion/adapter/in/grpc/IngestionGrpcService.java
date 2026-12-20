package com.shieldpay.fraud.ingestion.adapter.in.grpc;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.ingestion.application.Client;
import com.shieldpay.fraud.ingestion.application.Ledger.Decision;
import com.shieldpay.fraud.ingestion.application.Refused;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction.Answer;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest;
import com.shieldpay.fraud.services.v1.SubmitTransactionResponse;
import com.shieldpay.fraud.services.v1.TransactionIngestionServiceGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

public final class IngestionGrpcService extends TransactionIngestionServiceGrpc.TransactionIngestionServiceImplBase {

    private static final String STEP_UP_METHOD = "OTP"; // ASSUMED for every market; a dynamic factor as the RBI directions of 2025 ask for

    private final SubmitTransaction useCase;

    public IngestionGrpcService(SubmitTransaction useCase) {
        this.useCase = useCase;
    }

    @Override
    public void submitTransaction(SubmitTransactionRequest request, StreamObserver<SubmitTransactionResponse> observer) {
        Client client = ClientInterceptor.CLIENT.get();
        Answer answer;
        try {
            answer = useCase.submit(request, client);
        } catch (Refused e) {
            observer.onError((switch (e.reason()) {
                case INVALID -> Status.INVALID_ARGUMENT;
                case NOT_ALLOWED -> Status.PERMISSION_DENIED;
                case UNAVAILABLE -> Status.UNAVAILABLE;
            }).withDescription(e.getMessage()).asRuntimeException());
            return;
        }
        Decision decision = answer.decision();
        SubmitTransactionResponse.Builder response = SubmitTransactionResponse.newBuilder().setTransactionId(answer.transactionId()).setAction(SubmitTransaction.action(decision)).setIdempotentReplay(answer.replay())
                .setDecidedAt(Timestamp.newBuilder().setSeconds(decision.decidedAt().getEpochSecond()).setNanos(decision.decidedAt().getNano()));
        if (response.getAction() == DecisionAction.DECISION_ACTION_STEP_UP_AUTH) {
            response.setStepUpMethod(STEP_UP_METHOD);
        }
        if (client.may(Client.READ_SCORE)) {
            response.setRiskScore(decision.riskScore());
        }
        observer.onNext(response.build());
        observer.onCompleted();
    }
}
