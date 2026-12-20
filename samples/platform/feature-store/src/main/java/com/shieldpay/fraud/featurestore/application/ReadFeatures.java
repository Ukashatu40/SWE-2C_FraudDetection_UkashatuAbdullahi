package com.shieldpay.fraud.featurestore.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.FeatureRegistry.Feature;
import com.shieldpay.fraud.featurestore.application.FeatureRepository.Result;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** The use case of this service: resolve feature names against the registry and read them in one go. */
public final class ReadFeatures {

    private final FeatureRegistry registry;
    private final FeatureRepository repository;

    public ReadFeatures(FeatureRegistry registry, FeatureRepository repository) {
        this.registry = registry;
        this.repository = repository;
    }

    /** No names means every feature. A name that is not registered is reported as unavailable. */
    public CompletableFuture<Result> read(EnrichedTransaction tx, boolean record, Collection<String> names) {
        List<Feature> windows = new ArrayList<>();
        List<String> batch = new ArrayList<>();
        Set<String> unknown = new HashSet<>();
        for (String name : names.isEmpty() ? everything() : names) {
            if (registry.batchFeatures().contains(name)) {
                batch.add(name);
            } else {
                registry.feature(name).ifPresentOrElse(windows::add, () -> unknown.add(name));
            }
        }
        return repository.apply(tx, record, windows, batch).thenApply(r -> {
            unknown.addAll(r.unavailable());
            return new Result(r.values(), unknown);
        });
    }

    private List<String> everything() {
        List<String> all = new ArrayList<>(registry.batchFeatures());
        registry.features().forEach(f -> all.add(f.name()));
        return all;
    }
}
