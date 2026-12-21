package com.shieldpay.fraud.grpc;

import io.grpc.BindableService;
import io.grpc.Server;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.HealthStatusManager;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.grpc.MetricCollectingServerInterceptor;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/** Runs the gRPC server. On shutdown it reports NOT_SERVING first, then lets running calls finish. */
public final class GrpcServerLifecycle implements SmartLifecycle {

    /** Limits of the histogram in ms: the targets and deadlines of docs/03-architecture/sla.md. One place for all services, so one query fits all. */
    private static final double[] LATENCY_LIMITS_MS = {5, 10, 20, 25, 35, 50, 70, 100, 150, 250, 500};

    private final HealthStatusManager health = new HealthStatusManager();
    private final Server server;
    private volatile boolean running;

    public GrpcServerLifecycle(int port, MeterRegistry metrics, BindableService service, ServerInterceptor... interceptors) {
        this(port, metrics, List.of(service), interceptors);
    }

    public GrpcServerLifecycle(int port, MeterRegistry metrics, List<? extends BindableService> services, ServerInterceptor... interceptors) {
        metrics.config().meterFilter(latencyHistogram());
        NettyServerBuilder builder = NettyServerBuilder.forPort(port).executor(Executors.newVirtualThreadPerTaskExecutor()).intercept(new MetricCollectingServerInterceptor(metrics));
        services.forEach(s -> builder.addService(ServerInterceptors.intercept(s, interceptors)));
        this.server = builder.addService(health.getHealthService()).build();
    }

    private static MeterFilter latencyHistogram() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                return id.getName().equals("grpc.server.processing.duration")
                        ? DistributionStatisticConfig.builder().serviceLevelObjectives(Arrays.stream(LATENCY_LIMITS_MS).map(ms -> ms * 1e6).toArray()).build().merge(config) : config;
            }
        };
    }

    @Override
    public void start() {
        try {
            server.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        running = true;
        LoggerFactory.getLogger(getClass()).info("gRPC server listens on port {}", server.getPort());
    }

    @Override
    public void stop() {
        health.enterTerminalState();
        server.shutdown();
        try {
            if (!server.awaitTermination(20, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException e) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public int port() {
        return server.getPort();
    }
}
