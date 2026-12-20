package com.shieldpay.fraud.gateway.adapter.out.redis;

import com.shieldpay.fraud.gateway.application.RateLimiter.Limit;
import com.shieldpay.fraud.gateway.application.RateLimiter.Outcome;
import com.shieldpay.fraud.gateway.application.RateLimiter.Quota;
import com.shieldpay.fraud.gateway.application.SharedCounters;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** The limits in Redis instance B, one script call per request. */
public final class RedisCounters implements SharedCounters {

    private static final String LIMIT = "gw:limit:";
    private static final String FACTOR = "gw:factor:";

    private final RedisAsyncCommands<String, byte[]> redis;
    private final Duration timeout;
    private final byte[] script;
    private final String sha;

    public RedisCounters(RedisAsyncCommands<String, byte[]> redis, Duration timeout) {
        this.redis = redis;
        this.timeout = timeout;
        try (var in = RedisCounters.class.getResourceAsStream("/limits.lua")) {
            this.script = in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.sha = redis.digest(script);
    }

    @Override
    public Optional<Outcome> acquire(List<Limit> limits) {
        return acquire(limits, 0);
    }

    /** {@code nowMs} 0 means the clock of Redis. Tests set the time. */
    Optional<Outcome> acquire(List<Limit> limits, long nowMs) {
        boolean adaptive = limits.getFirst().adaptive();
        List<String> keys = new ArrayList<>();
        List<byte[]> args = new ArrayList<>(List.of(bytes(nowMs), bytes(adaptive ? 1 : 0)));
        for (Limit l : limits) {
            keys.add(LIMIT + l.key());
            args.add(bytes(l.max()));
            args.add(bytes(l.window().toMillis()));
        }
        if (adaptive) {
            keys.add(FACTOR + limits.getFirst().key());
        }
        String[] k = keys.toArray(String[]::new);
        byte[][] a = args.toArray(byte[][]::new);
        CompletionStage<List<Long>> call = redis.<List<Long>>evalsha(sha, ScriptOutputType.MULTI, k, a).exceptionallyCompose(e ->
                cause(e) instanceof RedisNoScriptException ? redis.eval(script, ScriptOutputType.MULTI, k, a) : CompletableFuture.failedFuture(e));
        try {
            List<Long> r = call.toCompletableFuture().copy().orTimeout(timeout.toNanos(), TimeUnit.NANOSECONDS).join();
            Quota quota = new Quota(r.get(2), r.get(3), seconds(r.get(4)));
            int refused = r.getFirst().intValue();
            return Optional.of(refused == 0 ? new Outcome(Optional.empty(), quota, 0) : new Outcome(Optional.of(limits.get(refused - 1).tier()), quota, seconds(r.get(1))));
        } catch (CompletionException e) {
            return Optional.empty();
        }
    }

    @Override
    public void tighten(String key, double factor, Duration time) {
        redis.set(FACTOR + key, Double.toString(factor).getBytes(StandardCharsets.US_ASCII), SetArgs.Builder.px(time)).toCompletableFuture().orTimeout(1, TimeUnit.SECONDS).join();
    }

    @Override
    public void release(String key) {
        redis.del(FACTOR + key).toCompletableFuture().orTimeout(1, TimeUnit.SECONDS).join();
    }

    private static long seconds(long ms) {
        return Math.max(1, Math.ceilDiv(ms, 1000));
    }

    private static byte[] bytes(long n) {
        return Long.toString(n).getBytes(StandardCharsets.US_ASCII);
    }

    static Throwable cause(Throwable e) {
        return e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
    }
}
