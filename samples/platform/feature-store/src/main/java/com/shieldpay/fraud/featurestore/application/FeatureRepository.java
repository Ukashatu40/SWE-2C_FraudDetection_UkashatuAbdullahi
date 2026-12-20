package com.shieldpay.fraud.featurestore.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.FeatureRegistry.Feature;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Port to the online store. */
public interface FeatureRepository {

    /** {@code unavailable} could not be read. A feature that is in neither part has no value. */
    record Result(Map<String, Object> values, Set<String> unavailable) {}

    /** Adds the transaction to its windows when {@code record} is set, then reads. Adding it twice changes nothing. */
    CompletableFuture<Result> apply(EnrichedTransaction tx, boolean record, Collection<Feature> windows, Collection<String> batch);
}
