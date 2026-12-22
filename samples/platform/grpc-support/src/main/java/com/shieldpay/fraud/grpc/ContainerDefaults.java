package com.shieldpay.fraud.grpc;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * What every service needs to run in a container (Day 14), in one place instead of twelve configurations.
 * <ul>
 * <li>{@code /healthz}: the process lives (liveness). The image's HEALTHCHECK and the liveness probe ask it [PDF p.16].
 * <li>{@code /readyz}: the service takes requests (readiness). False while it starts and as soon as it is asked to stop.
 * </ul>
 * Both on the ordinary HTTP port, next to {@code /actuator/health/*}, which the smoke test and Prometheus keep using.
 * A service can override any of them in its own configuration.
 */
public final class ContainerDefaults implements EnvironmentPostProcessor {

    static final Map<String, Object> DEFAULTS = Map.of(
            "management.endpoint.health.probes.enabled", "true",
            "management.endpoint.health.group.liveness.additional-path", "server:/healthz",
            "management.endpoint.health.group.readiness.additional-path", "server:/readyz",
            // Running calls may finish after SIGTERM. The pod gets 40 s (terminationGracePeriodSeconds): 10 s of preStop, then this shutdown.
            "spring.lifecycle.timeout-per-shutdown-phase", "25s");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource("container-defaults", DEFAULTS));
    }
}
