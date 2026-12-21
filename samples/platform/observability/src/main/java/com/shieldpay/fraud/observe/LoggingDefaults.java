package com.shieldpay.fraud.observe;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Makes the log standard the default of every service that has this module, before logging starts. A service can still
 * override it in its own configuration, which the test of the log fields would notice.
 */
public final class LoggingDefaults implements EnvironmentPostProcessor {

    static final String FORMAT = "logging.structured.format.console";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource("log-standard", Map.of(FORMAT, JsonLogFormatter.class.getName())));
    }
}
