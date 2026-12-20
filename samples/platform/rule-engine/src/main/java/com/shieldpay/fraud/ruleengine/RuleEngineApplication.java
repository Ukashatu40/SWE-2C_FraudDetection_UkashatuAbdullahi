package com.shieldpay.fraud.ruleengine;

import com.shieldpay.fraud.client.FeatureStoreClient;
import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import com.shieldpay.fraud.ruleengine.adapter.in.grpc.RuleEngineGrpcService;
import com.shieldpay.fraud.ruleengine.adapter.out.metrics.MicrometerObserver;
import com.shieldpay.fraud.ruleengine.application.EvaluateTransaction;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleSetFiles;
import com.shieldpay.fraud.rules.RuleSetHolder;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc;
import io.grpc.ManagedChannel;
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

    @Bean
    ServicePolicies servicePolicies(@Value("${platform.config-dir}") Path configDir) {
        return ServicePolicies.load(configDir);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel featureStore(@Value("${rule-engine.feature-store-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, FeatureStoreServiceGrpc.getGetFeaturesMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService shadowExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1000), new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, @Value("${rule-engine.budget}") Duration budget, ServicePolicies policies,
                                   RuleSetHolder rules, ReferenceData reference, ManagedChannel featureStore, ExecutorService shadowExecutor, MeterRegistry metrics) {
        EvaluateTransaction useCase = new EvaluateTransaction(rules, reference, new FeatureStoreClient(featureStore, "rule-engine", policies, metrics), new MicrometerObserver(metrics), shadowExecutor, budget);
        return new GrpcServerLifecycle(port, metrics, new RuleEngineGrpcService(useCase));
    }
}
