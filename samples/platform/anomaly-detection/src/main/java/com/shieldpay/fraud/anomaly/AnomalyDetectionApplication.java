package com.shieldpay.fraud.anomaly;

import com.shieldpay.fraud.anomaly.adapter.in.grpc.AnomalyDetectionGrpcService;
import com.shieldpay.fraud.anomaly.adapter.in.schedule.DriftSchedule;
import com.shieldpay.fraud.anomaly.adapter.out.metrics.MicrometerScoreObserver;
import com.shieldpay.fraud.anomaly.application.DriftMonitor;
import com.shieldpay.fraud.anomaly.application.ScoreObserver;
import com.shieldpay.fraud.anomaly.application.ScoreTransaction;
import com.shieldpay.fraud.client.FeatureStoreClient;
import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import com.shieldpay.fraud.ml.Deployment;
import com.shieldpay.fraud.ml.DriftWindow;
import com.shieldpay.fraud.ml.FeatureAssembler;
import com.shieldpay.fraud.ml.ModelPackage;
import com.shieldpay.fraud.ml.ModelScorer;
import com.shieldpay.fraud.ml.SelfTest;
import com.shieldpay.fraud.ml.onnx.OnnxRunner;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc;
import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AnomalyDetectionApplication {

    public static void main(String[] args) {
        SpringApplication.run(AnomalyDetectionApplication.class, args);
    }

    /** The loaded models. Closed when the service stops. */
    record Models(Deployment deployment, Map<String, ModelScorer> scorers) implements AutoCloseable {

        @Override
        public void close() {
            scorers.values().forEach(ModelScorer::close);
        }
    }

    @Bean
    FeatureAssembler featureAssembler(@Value("${platform.config-dir}") Path configs, @Value("${anomaly-detection.reference-file}") Path reference) {
        return FeatureAssembler.load(configs, FeatureRegistry.load(configs.resolve("features/windows.yaml")), ReferenceData.load(reference).countries());
    }

    /**
     * Loads every deployed version, checks it against the examples from training and warms it up. This happens before
     * the gRPC server starts, so no customer waits for a cold model. A model that fails stops the start.
     */
    @Bean
    Models models(@Value("${platform.config-dir}") Path configs, @Value("${anomaly-detection.model-dir}") Path directory, @Value("${anomaly-detection.warm-up-calls}") int calls, FeatureAssembler assembler) {
        Deployment deployment = Deployment.load(configs);
        Map<String, ModelScorer> scorers = new HashMap<>();
        for (String version : deployment.versions()) {
            ModelPackage model = ModelPackage.load(directory.resolve(version), assembler.names());
            if (deployment.requireApproval() && !deployment.challengers().contains(version) && model.approver() == null) {
                throw new IllegalStateException("model " + version + " may not decide: it has no approver");
            }
            ModelScorer scorer = new ModelScorer(model, new OnnxRunner(model.directory()), assembler.names());
            SelfTest.run(scorer, calls);
            scorers.put(version, scorer);
        }
        return new Models(deployment, scorers);
    }

    @Bean
    ServicePolicies servicePolicies(@Value("${platform.config-dir}") Path configs) {
        return ServicePolicies.load(configs);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel featureStore(@Value("${anomaly-detection.feature-store-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, FeatureStoreServiceGrpc.getGetFeaturesMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService shadowExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1000), new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    ScoreObserver scoreObserver(MeterRegistry metrics) {
        return new MicrometerScoreObserver(metrics);
    }

    @Bean
    DriftMonitor driftMonitor(Models models, FeatureAssembler assembler, ScoreObserver observer, @Value("${anomaly-detection.drift.window}") Duration window, @Value("${anomaly-detection.drift.minimum}") long minimum) {
        String champion = models.deployment().champion();
        return new DriftMonitor(champion, new DriftWindow(models.scorers().get(champion).model().reference(), window), assembler.names(), assembler.watched(), minimum, observer);
    }

    @Bean
    DriftSchedule driftSchedule(DriftMonitor monitor) {
        return new DriftSchedule(monitor);
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, Models models, FeatureAssembler assembler, ManagedChannel featureStore, ServicePolicies policies, DriftMonitor drift, ScoreObserver observer,
                                   ExecutorService shadowExecutor, MeterRegistry metrics) {
        FeatureStoreClient features = new FeatureStoreClient(featureStore, "anomaly-detection", policies, metrics);
        ScoreTransaction useCase = new ScoreTransaction(models.deployment(), models.scorers(), assembler, features, drift, observer, shadowExecutor);
        return new GrpcServerLifecycle(port, metrics, new AnomalyDetectionGrpcService(useCase));
    }
}
