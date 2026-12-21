package com.shieldpay.fraud.ingestion.adapter.in.grpc;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.ingestion.application.Client;
import com.shieldpay.fraud.ingestion.application.Ledger.Decision;
import com.shieldpay.fraud.ingestion.application.Refused;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction.Answer;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction;
import com.shieldpay.fraud.observe.SpanAttributes;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest;
import com.shieldpay.fraud.services.v1.SubmitTransactionResponse;
import com.shieldpay.fraud.services.v1.TransactionIngestionServiceGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class IngestionGrpcService extends TransactionIngestionServiceGrpc.TransactionIngestionServiceImplBase {

    private static final String STEP_UP_METHOD = "OTP"; // ASSUMED for every market; a dynamic factor as the RBI directions of 2025 ask for

    private static final Logger LOG = LoggerFactory.getLogger(IngestionGrpcService.class);

    private final SubmitTransaction useCase;

    public IngestionGrpcService(SubmitTransaction useCase) {
        this.useCase = useCase;
    }

    @Override
    public void submitTransaction(SubmitTransactionRequest request, StreamObserver<SubmitTransactionResponse> observer) {
        Client client = ClientInterceptor.CLIENT.get();
        SpanAttributes.set(SpanAttributes.CLIENT_ID, client.id());
        Answer answer;
        try {
            answer = useCase.submit(request, client);
        } catch (Refused e) {
            SpanAttributes.set(SpanAttributes.SUBMISSION_RESULT, e.reason().name());
            LOG.atWarn().addKeyValue("event.action", "payment-refused").addKeyValue("event.outcome", "failure").addKeyValue("fraud.client_id", client.id())
                    .log("{}: {}", e.reason(), e.getMessage());
            observer.onError((switch (e.reason()) {
                case INVALID -> Status.INVALID_ARGUMENT;
                case NOT_ALLOWED -> Status.PERMISSION_DENIED;
                case UNAVAILABLE -> Status.UNAVAILABLE;
            }).withDescription(e.getMessage()).asRuntimeException());
            return;
        }
        Decision decision = answer.decision();
        SpanAttributes.set(SpanAttributes.TRANSACTION_ID, answer.transactionId());
        SubmitTransactionResponse.Builder response = SubmitTransactionResponse.newBuilder().setTransactionId(answer.transactionId()).setAction(SubmitTransaction.action(decision)).setIdempotentReplay(answer.replay())
                .setDecidedAt(Timestamp.newBuilder().setSeconds(decision.decidedAt().getEpochSecond()).setNanos(decision.decidedAt().getNano()));
        if (response.getAction() == DecisionAction.DECISION_ACTION_STEP_UP_AUTH) {
            response.setStepUpMethod(STEP_UP_METHOD);
        }
        if (client.may(Client.READ_SCORE)) {
            response.setRiskScore(decision.riskScore());
        }
        SpanAttributes.set(SpanAttributes.SUBMISSION_RESULT, response.getAction().name());
        observer.onNext(response.build());
        observer.onCompleted();
    }
}
