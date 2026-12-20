package com.shieldpay.fraud.ruleengine;

import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import com.shieldpay.fraud.ruleengine.adapter.in.grpc.RuleEngineGrpcService;
import com.shieldpay.fraud.ruleengine.adapter.out.featurestore.FeatureStoreClient;
import com.shieldpay.fraud.ruleengine.adapter.out.metrics.MicrometerObserver;
import com.shieldpay.fraud.ruleengine.application.EvaluateTransaction;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleSetFiles;
import com.shieldpay.fraud.rules.RuleSetHolder;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class RuleEngineApplication {

    public static void main(String[] args) {
        SpringApplication.run(RuleEngineApplication.class, args);
    }

    /** A rule that does not compile stops the start. A pod never runs with half a rule set. */
    @Bean
    RuleSetHolder ruleSets(@Value("${platform.config-dir}") Path configDir) {
        FeatureRegistry registry = FeatureRegistry.load(configDir.resolve("features/windows.yaml"));
        RuleCompiler compiler = new RuleCompiler(configDir.resolve("rules/rule.schema.json"), registry);
        return new RuleSetHolder(RuleSetFiles.load(configDir.resolve("rules"), compiler));
    }

    @Bean
    ReferenceData referenceData(@Value("${rule-engine.reference-file}") Path file) {
        return ReferenceData.load(file);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel featureStore(@Value("${rule-engine.feature-store.target}") String target) {
        // Plain text here. In the cluster the Istio sidecar adds mutual TLS.
        return NettyChannelBuilder.forTarget(target).usePlaintext().build();
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService shadowExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1000), new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, @Value("${rule-engine.feature-store.deadline}") Duration deadline, @Value("${rule-engine.budget}") Duration budget,
                                   RuleSetHolder rules, ReferenceData reference, ManagedChannel featureStore, ExecutorService shadowExecutor, MeterRegistry metrics) {
        EvaluateTransaction useCase = new EvaluateTransaction(rules, reference, new FeatureStoreClient(featureStore, deadline, metrics), new MicrometerObserver(metrics), shadowExecutor, budget);
        return new GrpcServerLifecycle(port, metrics, new RuleEngineGrpcService(useCase));
    }
}
