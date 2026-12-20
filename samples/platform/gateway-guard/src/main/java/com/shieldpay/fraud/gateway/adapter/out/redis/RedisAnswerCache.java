package com.shieldpay.fraud.gateway.adapter.out.redis;

import com.shieldpay.fraud.gateway.application.AnswerCache;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

public final class RedisAnswerCache implements AnswerCache {

    private static final String PREFIX = "gw:answer:";

    private final RedisAsyncCommands<String, byte[]> redis;
    private final Duration timeout;
    private final Duration age;

    public RedisAnswerCache(RedisAsyncCommands<String, byte[]> redis, Duration timeout, Duration age) {
        this.redis = redis;
        this.timeout = timeout;
        this.age = age;
    }

    @Override
    public Optional<byte[]> get(String key) {
        try {
            return Optional.ofNullable(redis.get(PREFIX + key).toCompletableFuture().copy().orTimeout(timeout.toNanos(), TimeUnit.NANOSECONDS).join());
        } catch (CompletionException e) {
            return Optional.empty();
        }
    }

    /** Nobody waits for it. If it fails, the next request asks the service. */
    @Override
    public void put(String key, byte[] answer) {
        redis.set(PREFIX + key, answer, SetArgs.Builder.px(age));
    }
}
