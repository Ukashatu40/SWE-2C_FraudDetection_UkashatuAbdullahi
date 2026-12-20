package com.shieldpay.fraud.client;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.FeatureReader;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc;
import com.shieldpay.fraud.services.v1.FeatureValue;
import com.shieldpay.fraud.services.v1.GetFeaturesRequest;
import com.shieldpay.fraud.services.v1.GetFeaturesResponse;
import io.grpc.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Reads features for rule-engine and anomaly-detection. */
public final class FeatureStoreClient implements FeatureReader {

    private final GuardedCall<GetFeaturesRequest, GetFeaturesResponse> call;
    private final String consumer;

    public FeatureStoreClient(Channel channel, String consumer, ServicePolicies policies, MeterRegistry metrics) {
        this.call = new GuardedCall<>(channel, FeatureStoreServiceGrpc.getGetFeaturesMethod(), policies, metrics);
        this.consumer = consumer;
    }

    @Override
    public Features recordAndRead(EnrichedTransaction tx, Set<String> names) {
        GetFeaturesRequest request = GetFeaturesRequest.newBuilder().setCardNumberHash(tx.getCore().getCardNumberHash()).setDeviceFingerprintHash(tx.getCore().getDeviceFingerprintHash())
                .setConsumer(consumer).setTransactionId(tx.getCore().getTransactionId()).addAllFeatureNames(names).setRecordTransaction(true).setTransaction(tx).build();
        return call.call(request).map(response -> {
            Map<String, Object> values = new HashMap<>();
            response.getFeaturesMap().forEach((name, v) -> {
                Object value = value(v);
                if (value != null) {
                    values.put(name, value);
                }
            });
            return new Features(values, Set.copyOf(response.getMissingList()));
        }).orElseGet(() -> Features.allUnavailable(names));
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
