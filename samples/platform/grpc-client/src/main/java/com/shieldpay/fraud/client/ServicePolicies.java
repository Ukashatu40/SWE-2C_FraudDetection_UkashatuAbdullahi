package com.shieldpay.fraud.client;

import io.grpc.MethodDescriptor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Deadlines, retries and the circuit breaker of configs/grpc/service-policies.yaml. No service repeats these numbers. */
public record ServicePolicies(Map<String, Policy> policies, Breaker breaker) {

    public record Policy(Duration deadline, int attempts, double initialBackoffMs, double maxBackoffMs, double multiplier) {}

    public record Breaker(int windowSeconds, float failureRatePercent, int minimumCalls, Duration open, int trialCalls) {}

    public static ServicePolicies load(Path configs) {
        try {
            JsonNode root = new YAMLMapper().readTree(Files.readString(configs.resolve("grpc/service-policies.yaml")));
            Map<String, Policy> policies = new HashMap<>();
            for (JsonNode n : root.get("rpcs")) {
                // Jackson does not resolve YAML aliases and returns their name. The aliases are named like their entries.
                JsonNode retry = n.get("retry").isString() ? root.get("retry_defaults").get(n.get("retry").asString()) : n.get("retry");
                policies.put(n.get("rpc").asString(), new Policy(Duration.ofMillis(n.get("deadline_ms").asLong()), retry.get("max_attempts").asInt(), retry.path("initial_backoff_ms").asDouble(0),
                        retry.path("max_backoff_ms").asDouble(0), retry.path("backoff_multiplier").asDouble(1)));
            }
            JsonNode b = root.get("circuit_breaker");
            return new ServicePolicies(Map.copyOf(policies), new Breaker(b.get("window_s").asInt(), (float) b.get("failure_rate_percent").asDouble(), b.get("minimum_calls").asInt(),
                    Duration.ofSeconds(b.get("open_s").asLong()), b.get("trial_calls").asInt()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Policy of(MethodDescriptor<?, ?> method) {
        Policy policy = policies.get(method.getFullMethodName());
        if (policy == null) {
            throw new IllegalArgumentException("no policy for " + method.getFullMethodName());
        }
        return policy;
    }

    /** The retry rule in the form that a gRPC channel understands. gRPC keeps retries inside the deadline of the call. */
    public Map<String, ?> serviceConfig(MethodDescriptor<?, ?> method) {
        Policy p = of(method);
        Map<String, Object> config = new HashMap<>();
        config.put("name", List.of(Map.of("service", method.getServiceName())));
        if (p.attempts() > 1) {
            config.put("retryPolicy", Map.of("maxAttempts", (double) p.attempts(), "initialBackoff", seconds(p.initialBackoffMs()), "maxBackoff", seconds(p.maxBackoffMs()),
                    "backoffMultiplier", p.multiplier(), "retryableStatusCodes", List.of("UNAVAILABLE")));
        }
        return Map.of("methodConfig", List.of(config));
    }

    private static String seconds(double ms) {
        return ms / 1000 + "s";
    }
}
