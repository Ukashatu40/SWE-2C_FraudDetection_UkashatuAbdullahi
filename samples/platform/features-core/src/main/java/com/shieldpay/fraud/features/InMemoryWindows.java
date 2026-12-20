package com.shieldpay.fraud.features;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.FeatureRegistry.Feature;
import com.shieldpay.fraud.features.FeatureRegistry.Stream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Window store for backtests and tests. Same results as the Redis store, one thread only. */
public final class InMemoryWindows {

    private static final Comparator<WindowEntry> ORDER = Comparator.comparingLong(WindowEntry::at).thenComparing(WindowEntry::encode);

    private final FeatureRegistry registry;
    private final Map<String, ArrayList<WindowEntry>> entries = new HashMap<>();

    public InMemoryWindows(FeatureRegistry registry) {
        this.registry = registry;
    }

    /** Adds the transaction to its streams when {@code record} is set, then computes the wanted features. */
    public Map<String, Object> apply(EnrichedTransaction tx, boolean record, Collection<Feature> wanted) {
        WindowEntry entry = WindowEntry.of(tx);
        Map<String, Object> result = new HashMap<>();
        for (Stream stream : registry.streams()) {
            Optional<String> entity = stream.entity(tx);
            if (entity.isEmpty()) {
                continue;
            }
            String key = stream.key(entity.get());
            if (record && stream.accepts(tx)) {
                add(entries.computeIfAbsent(key, k -> new ArrayList<>()), entry, stream);
            }
            List<WindowEntry> list = entries.getOrDefault(key, new ArrayList<>());
            for (Feature f : wanted) {
                if (f.stream().equals(stream.id())) {
                    Object value = WindowMath.compute(list, entry.at(), f, entry.id());
                    if (value != null) {
                        result.put(f.name(), value);
                    }
                }
            }
        }
        return result;
    }

    private static void add(ArrayList<WindowEntry> list, WindowEntry entry, Stream stream) {
        int at = list.size();
        while (at > 0 && ORDER.compare(list.get(at - 1), entry) > 0) {
            at--;
        }
        if (at > 0 && list.get(at - 1).equals(entry)) {
            return;
        }
        list.add(at, entry);
        long oldest = entry.at() - stream.retention().toMillis();
        list.removeIf(e -> e.at() <= oldest);
        if (list.size() > stream.cap()) {
            list.subList(0, list.size() - stream.cap()).clear();
        }
    }
}
