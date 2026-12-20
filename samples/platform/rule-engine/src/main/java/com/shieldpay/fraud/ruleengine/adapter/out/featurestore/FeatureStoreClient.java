package com.shieldpay.fraud.ruleengine.adapter.out.featurestore;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.ruleengine.application.FeatureReader;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc.FeatureStoreServiceBlockingStub;
import com.shieldpay.fraud.services.v1.FeatureValue;
import com.shieldpay.fraud.services.v1.GetFeaturesRequest;
import com.shieldpay.fraud.services.v1.GetFeaturesResponse;
import io.grpc.Channel;
import io.grpc.StatusRuntimeException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class FeatureStoreClient implements FeatureReader {

    private final FeatureStoreServiceBlockingStub stub;
    private final Duration deadline;
    private final MeterRegistry metrics;

    public FeatureStoreClient(Channel channel, Duration deadline, MeterRegistry metrics) {
        this.stub = FeatureStoreServiceGrpc.newBlockingStub(channel);
        this.deadline = deadline;
        this.metrics = metrics;
    }

    @Override
    public Features recordAndRead(EnrichedTransaction tx, Set<String> names) {
        GetFeaturesRequest request = GetFeaturesRequest.newBuilder().setCardNumberHash(tx.getCore().getCardNumberHash()).setDeviceFingerprintHash(tx.getCore().getDeviceFingerprintHash())
                .setConsumer("rule-engine").setTransactionId(tx.getCore().getTransactionId()).addAllFeatureNames(names).setRecordTransaction(true).setTransaction(tx).build();
        try {
            // gRPC also applies the deadline of the incoming call, whichever comes first.
            GetFeaturesResponse response = stub.withDeadlineAfter(deadline.toNanos(), TimeUnit.NANOSECONDS).getFeatures(request);
            Map<String, Object> values = new HashMap<>();
            response.getFeaturesMap().forEach((name, v) -> {
                Object value = value(v);
                if (value != null) {
                    values.put(name, value);
                }
            });
            return new Features(values, Set.copyOf(response.getMissingList()));
        } catch (StatusRuntimeException e) {
            metrics.counter("feature_store_failures_total", "status", e.getStatus().getCode().name()).increment();
            return Features.allUnavailable(names);
        }
    }

    private static Object value(FeatureValue v) {
        return switch (v.getValueCase()) {
            case DOUBLE_VALUE -> v.getDoubleValue();
            case INT_VALUE -> (double) v.getIntValue();
            case STRING_VALUE -> v.getStringValue();
            case BOOL_VALUE -> v.getBoolValue();
            case VALUE_NOT_SET -> null;
        };
    }
}
