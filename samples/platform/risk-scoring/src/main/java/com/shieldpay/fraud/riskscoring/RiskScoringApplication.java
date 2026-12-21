package com.shieldpay.fraud.riskscoring;

import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import com.shieldpay.fraud.risk.Decider;
import com.shieldpay.fraud.risk.RiskPolicy;
import com.shieldpay.fraud.riskscoring.adapter.in.grpc.RiskScoringGrpcService;
import com.shieldpay.fraud.riskscoring.adapter.out.engines.EngineClients;
import com.shieldpay.fraud.riskscoring.adapter.out.metrics.MicrometerDecisionObserver;
import com.shieldpay.fraud.riskscoring.adapter.out.tracing.TracingDecisionObserver;
import com.shieldpay.fraud.riskscoring.application.ComputeScore;
import com.shieldpay.fraud.services.v1.AnomalyDetectionServiceGrpc;
import com.shieldpay.fraud.services.v1.GraphAnalysisServiceGrpc;
import com.shieldpay.fraud.services.v1.RuleEngineServiceGrpc;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class RiskScoringApplication {

    public static void main(String[] args) {
        SpringApplication.run(RiskScoringApplication.class, args);
    }

    /** A policy with a mistake stops the start. */
    @Bean
    RiskPolicy riskPolicy(@Value("${platform.config-dir}") Path configs) {
        return RiskPolicy.load(configs);
    }

    @Bean
    ServicePolicies servicePolicies(@Value("${platform.config-dir}") Path configs) {
        return ServicePolicies.load(configs);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel ruleEngine(@Value("${risk-scoring.rule-engine-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, RuleEngineServiceGrpc.getEvaluateMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel anomalyDetection(@Value("${risk-scoring.anomaly-detection-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, AnomalyDetectionServiceGrpc.getScoreMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel graphAnalysis(@Value("${risk-scoring.graph-analysis-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, GraphAnalysisServiceGrpc.getAnalyseRelationshipsMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService engineExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, RiskPolicy policy, ServicePolicies policies, ManagedChannel ruleEngine, ManagedChannel anomalyDetection, ManagedChannel graphAnalysis,
                                   ExecutorService engineExecutor, MeterRegistry metrics) {
        EngineClients engines = new EngineClients(ruleEngine, anomalyDetection, graphAnalysis, policies, metrics);
        // The context carries the deadline of the caller into the engine calls.
        ComputeScore useCase = new ComputeScore(new Decider(policy), engines, Context.currentContextExecutor(engineExecutor), new TracingDecisionObserver(new MicrometerDecisionObserver(metrics)), Clock.systemUTC());
        return new GrpcServerLifecycle(port, metrics, new RiskScoringGrpcService(useCase));
    }
}
