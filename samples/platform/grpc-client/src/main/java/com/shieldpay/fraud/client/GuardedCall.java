package com.shieldpay.fraud.client;

import com.shieldpay.fraud.observe.LogEvery;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ManagedChannel;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ClientCalls;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One call to another service, with the deadline and the circuit breaker of the service policies. An empty result means
 * that the caller has to use its fallback. While the circuit is open the answer is empty at once, which gives the
 * other service time to recover.
 */
public final class GuardedCall<Q, R> {

    /** Errors of the caller. They say nothing about the health of the other service. */
    private static final Set<Status.Code> NOT_ITS_FAULT = Set.of(Status.Code.INVALID_ARGUMENT, Status.Code.NOT_FOUND, Status.Code.FAILED_PRECONDITION, Status.Code.PERMISSION_DENIED, Status.Code.CANCELLED);

    private static final Logger LOG = LoggerFactory.getLogger(GuardedCall.class);
    /** configs/observability/logging.yaml per_transaction: a fallback is logged at most every 10 seconds per call and reason. */
    private static final Duration LOG_EVERY = Duration.ofSeconds(10);

    private final LogEvery fallbacks = new LogEvery(LOG_EVERY);
    private final Channel channel;
    private final MethodDescriptor<Q, R> method;
    private final Duration deadline;
    private final CircuitBreaker breaker;
    private final MeterRegistry metrics;

    public GuardedCall(Channel channel, MethodDescriptor<Q, R> method, ServicePolicies policies, MeterRegistry metrics) {
        ServicePolicies.Breaker b = policies.breaker();
        this.channel = channel;
        this.method = method;
        this.deadline = policies.of(method).deadline();
        this.metrics = metrics;
        this.breaker = CircuitBreaker.of(method.getFullMethodName(), CircuitBreakerConfig.custom().slidingWindow(b.windowSeconds(), b.minimumCalls(), SlidingWindowType.TIME_BASED)
                .failureRateThreshold(b.failureRatePercent()).waitDurationInOpenState(b.open()).permittedNumberOfCallsInHalfOpenState(b.trialCalls()).build());
        Gauge.builder("circuit_breaker_open", breaker, c -> c.getState() == CircuitBreaker.State.OPEN ? 1 : 0).tag("call", method.getBareMethodName()).strongReference(true).register(metrics);
    }

    /** Plain text here. In the cluster the Istio sidecar adds mutual TLS. */
    public static ManagedChannel channel(String target, MethodDescriptor<?, ?> method, ServicePolicies policies) {
        return NettyChannelBuilder.forTarget(target).usePlaintext().defaultServiceConfig(policies.serviceConfig(method)).build();
    }

    public Optional<R> call(Q request) {
        if (!breaker.tryAcquirePermission()) {
            return failed("CIRCUIT_OPEN");
        }
        long start = System.nanoTime();
        try {
            // gRPC also applies the deadline of the incoming call, whichever comes first.
            R response = ClientCalls.blockingUnaryCall(channel, method, CallOptions.DEFAULT.withDeadlineAfter(deadline.toNanos(), TimeUnit.NANOSECONDS), request);
            breaker.onSuccess(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            return Optional.of(response);
        } catch (StatusRuntimeException e) {
            Status.Code code = e.getStatus().getCode();
            if (NOT_ITS_FAULT.contains(code)) {
                breaker.releasePermission();
            } else {
                breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
            }
            return failed(code.name());
        } catch (RuntimeException e) {
            breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
            throw e;
        }
    }

    private Optional<R> failed(String reason) {
        metrics.counter("service_calls_failed_total", "call", method.getBareMethodName(), "reason", reason).increment();
        fallbacks.due(reason).ifPresent(n -> LOG.atWarn().addKeyValue("event.action", "fallback").addKeyValue("event.outcome", "failure")
                .log("{} ended with {}: {} time(s) in the last {} s; the caller used its fallback", method.getBareMethodName(), reason, n, LOG_EVERY.toSeconds()));
        return Optional.empty();
    }
}
