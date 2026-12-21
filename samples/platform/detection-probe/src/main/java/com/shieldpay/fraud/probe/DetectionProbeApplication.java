package com.shieldpay.fraud.probe;

import com.shieldpay.fraud.probe.adapter.in.schedule.ProbeSchedule;
import com.shieldpay.fraud.probe.adapter.out.metrics.MicrometerProbeObserver;
import com.shieldpay.fraud.probe.adapter.out.scenarios.ScenarioFile;
import com.shieldpay.fraud.probe.adapter.out.scoring.RiskScoringClient;
import com.shieldpay.fraud.probe.application.RunProbe;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class DetectionProbeApplication {

    public static void main(String[] args) {
        SpringApplication.run(DetectionProbeApplication.class, args);
    }

    /** Plain text here. In the cluster the Istio sidecar adds mutual TLS. */
    @Bean(destroyMethod = "shutdown")
    ManagedChannel riskScoring(@Value("${probe.risk-scoring-target}") String target) {
        return NettyChannelBuilder.forTarget(target).usePlaintext().build();
    }

    @Bean
    ProbeSchedule probeSchedule(@Value("${platform.config-dir}") Path configs, ManagedChannel riskScoring, MeterRegistry metrics) {
        ScenarioFile file = ScenarioFile.load(configs);
        Clock clock = Clock.systemUTC();
        return new ProbeSchedule(new RunProbe(file.scenarios(), new RiskScoringClient(riskScoring), new MicrometerProbeObserver(metrics, clock), clock), file.every());
    }
}
