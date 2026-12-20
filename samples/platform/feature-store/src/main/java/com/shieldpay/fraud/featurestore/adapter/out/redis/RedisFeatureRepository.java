package com.shieldpay.fraud.featurestore.adapter.out.redis;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.Aggregate;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.FeatureRegistry.Feature;
import com.shieldpay.fraud.features.FeatureRegistry.Stream;
import com.shieldpay.fraud.features.WindowEntry;
import com.shieldpay.fraud.featurestore.application.FeatureRepository;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * Window features in Redis: one sorted set per entity and stream, scored by receive time. One script call per entity
 * records the transaction and reads the windows. The calls run in parallel, and one that fails or is late only costs
 * the features of that entity.
 */
public final class RedisFeatureRepository implements FeatureRepository {

    private final FeatureRegistry registry;
    private final RedisClusterAsyncCommands<String, String> redis;
    private final Duration timeout;
    private final String script;
    private final String sha;

    /** Works with a single Redis as well as with a cluster: all keys of one call share a hash tag. */
    public RedisFeatureRepository(FeatureRegistry registry, RedisClusterAsyncCommands<String, String> redis, Duration timeout) {
        this.registry = registry;
        this.redis = redis;
        this.timeout = timeout;
        try (var in = RedisFeatureRepository.class.getResourceAsStream("/windows.lua")) {
            this.script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.sha = redis.digest(script);
    }

    @Override
    public CompletableFuture<Result> apply(EnrichedTransaction tx, boolean record, Collection<Feature> windows, Collection<String> batch) {
        WindowEntry entry = WindowEntry.of(tx);
        Map<String, List<Stream>> byEntity = new LinkedHashMap<>();
        for (Stream stream : registry.streams()) {
            boolean wanted = windows.stream().anyMatch(f -> f.stream().equals(stream.id()));
            Optional<String> entity = stream.entity(tx);
            if (entity.isPresent() && (wanted || record && stream.accepts(tx))) {
                byEntity.computeIfAbsent(stream.scope(), s -> new ArrayList<>()).add(stream);
            }
        }
        List<CompletableFuture<Result>> parts = new ArrayList<>();
        byEntity.values().forEach(streams -> parts.add(entity(tx, entry, record, streams, windows)));
        if (!batch.isEmpty()) {
            parts.add(batch(tx.getCore().getCardNumberHash(), List.copyOf(batch)));
        }
        return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).thenApply(done -> {
            Result all = new Result(new HashMap<>(), new HashSet<>());
            for (CompletableFuture<Result> part : parts) {
                all.values().putAll(part.join().values());
                all.unavailable().addAll(part.join().unavailable());
            }
            return all;
        });
    }

    private CompletableFuture<Result> entity(EnrichedTransaction tx, WindowEntry entry, boolean record, List<Stream> streams, Collection<Feature> windows) {
        List<String> keys = new ArrayList<>();
        List<String> args = new ArrayList<>(List.of(Long.toString(entry.at()), entry.id(), entry.encode()));
        List<Feature> order = new ArrayList<>();
        for (Stream stream : streams) {
            List<Feature> wanted = windows.stream().filter(f -> f.stream().equals(stream.id())).toList();
            keys.add(stream.key(stream.entity(tx).orElseThrow()));
            long longest = wanted.stream().mapToLong(f -> f.window().toMillis()).max().orElse(0);
            args.addAll(List.of(Long.toString(stream.retention().toMillis()), Integer.toString(stream.cap()), record && stream.accepts(tx) ? "1" : "0",
                    Long.toString(longest), Integer.toString(wanted.size())));
            for (Feature f : wanted) {
                args.addAll(List.of(f.aggregate().name(), Integer.toString(f.column().ordinal() + 1), Long.toString(f.window().toMillis())));
            }
            order.addAll(wanted);
        }
        String[] k = keys.toArray(String[]::new);
        String[] a = args.toArray(String[]::new);
        CompletionStage<List<Object>> call = redis.<List<Object>>evalsha(sha, ScriptOutputType.MULTI, k, a).exceptionallyCompose(e ->
                cause(e) instanceof RedisNoScriptException ? redis.eval(script, ScriptOutputType.MULTI, k, a) : CompletableFuture.failedFuture(e));
        return guarded(call.thenApply(values -> {
            Map<String, Object> result = new HashMap<>();
            for (int i = 0; i < order.size(); i++) {
                if (values.get(i) instanceof String text) {
                    result.put(order.get(i).name(), order.get(i).aggregate() == Aggregate.PREVIOUS ? text : (Object) Double.valueOf(text));
                }
            }
            return new Result(result, Set.of());
        }), order.stream().map(Feature::name).toList());
    }

    private CompletableFuture<Result> batch(String card, List<String> names) {
        return guarded(redis.hmget("fs:b:{cardholder:" + card + "}", names.toArray(String[]::new)).thenApply(values -> {
            Map<String, Object> result = new HashMap<>();
            values.forEach(v -> v.ifHasValue(text -> result.put(v.getKey(), text.equals("true") || text.equals("false") ? (Object) Boolean.valueOf(text) : Double.valueOf(text))));
            return new Result(result, Set.of());
        }), names);
    }

    private CompletableFuture<Result> guarded(CompletionStage<Result> stage, List<String> names) {
        return stage.toCompletableFuture().copy().orTimeout(timeout.toNanos(), TimeUnit.NANOSECONDS).exceptionally(e -> new Result(Map.of(), Set.copyOf(names)));
    }

    private static Throwable cause(Throwable e) {
        return e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
    }
}
