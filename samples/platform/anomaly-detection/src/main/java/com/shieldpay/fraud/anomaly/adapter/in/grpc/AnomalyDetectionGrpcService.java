package com.shieldpay.fraud.anomaly.adapter.in.grpc;

import com.shieldpay.fraud.anomaly.application.ScoreTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.observe.SpanAttributes;
import com.shieldpay.fraud.services.v1.AnomalyDetectionServiceGrpc;
import com.shieldpay.fraud.services.v1.ScoreRequest;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/** Checks the request, calls the use case and maps its result to the contract. */
public final class AnomalyDetectionGrpcService extends AnomalyDetectionServiceGrpc.AnomalyDetectionServiceImplBase {

    private final ScoreTransaction useCase;

    public AnomalyDetectionGrpcService(ScoreTransaction useCase) {
        this.useCase = useCase;
    }

    @Override
    public void score(ScoreRequest request, StreamObserver<ScoreResponse> observer) {
        TransactionCore core = request.getTransaction().getCore();
        if (core.getTransactionId().isEmpty() || core.getCardNumberHash().isEmpty() || !core.hasReceivedAt()) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription("transaction_id, card_number_hash and received_at are required").asRuntimeException());
            return;
        }
        ScoreTransaction.Result r = useCase.score(request.getTransaction());
        r.modelScores().stream().filter(m -> m.getRole() == ModelRole.MODEL_ROLE_CHAMPION).findFirst().ifPresent(m -> SpanAttributes.set(SpanAttributes.MODEL_VERSION, m.getModelVersion()));
        observer.onNext(ScoreResponse.newBuilder().setMlScore(r.score()).addAllModelScores(r.modelScores()).addAllTopContributions(r.contributions()).setExplanationMethod("SHAP")
                .addAllMissingFeatures(r.unavailable()).setInferenceMicros((int) (r.nanos() / 1000)).build());
        observer.onCompleted();
        r.shadowWork().run();
    }
}
