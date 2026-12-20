package com.shieldpay.fraud.featurestore.adapter.in.grpc;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.featurestore.application.ReadFeatures;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc;
import com.shieldpay.fraud.services.v1.FeatureValue;
import com.shieldpay.fraud.services.v1.GetFeaturesRequest;
import com.shieldpay.fraud.services.v1.GetFeaturesResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;

/** Checks the request, calls the use case and maps its result to the contract. */
public final class FeatureStoreGrpcService extends FeatureStoreServiceGrpc.FeatureStoreServiceImplBase {

    private final ReadFeatures useCase;
    private final MeterRegistry metrics;

    public FeatureStoreGrpcService(ReadFeatures useCase, MeterRegistry metrics) {
        this.useCase = useCase;
        this.metrics = metrics;
    }

    @Override
    public void getFeatures(GetFeaturesRequest request, StreamObserver<GetFeaturesResponse> observer) {
        TransactionCore core = request.getTransaction().getCore();
        if (request.hasTransaction() || request.getRecordTransaction()) {
            if (core.getTransactionId().isEmpty() || !core.hasReceivedAt()) {
                observer.onError(Status.INVALID_ARGUMENT.withDescription("the transaction needs an id and a receive time").asRuntimeException());
                return;
            }
        }
        EnrichedTransaction tx = request.hasTransaction() ? request.getTransaction() : lookup(request);
        useCase.read(tx, request.getRecordTransaction(), request.getFeatureNamesList()).whenComplete((result, error) -> {
            if (error != null) {
                observer.onError(Status.INTERNAL.withCause(error).asRuntimeException());
                return;
            }
            GetFeaturesResponse.Builder response = GetFeaturesResponse.newBuilder().setAsOf(tx.getCore().getReceivedAt()).addAllMissing(result.unavailable());
            result.values().forEach((name, value) -> response.putFeatures(name, value(value)));
            if (!result.unavailable().isEmpty()) {
                metrics.counter("features_unavailable_total").increment(result.unavailable().size());
            }
            observer.onNext(response.build());
            observer.onCompleted();
        });
    }

    /** A read without a transaction looks at the windows as they are now. */
    private static EnrichedTransaction lookup(GetFeaturesRequest r) {
        Instant now = Instant.now();
        return EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId(r.getTransactionId()).setCardNumberHash(r.getCardNumberHash())
                .setDeviceFingerprintHash(r.getDeviceFingerprintHash()).setReceivedAt(Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()))).build();
    }

    private static FeatureValue value(Object value) {
        FeatureValue.Builder b = FeatureValue.newBuilder();
        return switch (value) {
            case Double d -> b.setDoubleValue(d).build();
            case Boolean x -> b.setBoolValue(x).build();
            default -> b.setStringValue((String) value).build();
        };
    }
}
