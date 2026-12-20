package com.shieldpay.fraud.anomaly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.anomaly.adapter.in.grpc.AnomalyDetectionGrpcService;
import com.shieldpay.fraud.anomaly.adapter.out.metrics.MicrometerScoreObserver;
import com.shieldpay.fraud.anomaly.application.DriftMonitor;
import com.shieldpay.fraud.anomaly.application.ScoreTransaction;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.DeviceEnrichment;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.MerchantRef;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.features.FeatureReader.Features;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.ml.Deployment;
import com.shieldpay.fraud.ml.DriftWindow;
import com.shieldpay.fraud.ml.FeatureAssembler;
import com.shieldpay.fraud.ml.ModelPackage;
import com.shieldpay.fraud.ml.ModelScorer;
import com.shieldpay.fraud.ml.SelfTest;
import com.shieldpay.fraud.ml.onnx.OnnxRunner;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.services.v1.AnomalyDetectionServiceGrpc;
import com.shieldpay.fraud.services.v1.ScoreRequest;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ScoreTransactionTest {

    private static final Path ROOT = Path.of(System.getProperty("repo.root"));
    private static final Path CONFIGS = ROOT.resolve("configs");
    private static final FeatureAssembler ASSEMBLER = FeatureAssembler.load(CONFIGS, FeatureRegistry.load(CONFIGS.resolve("features/windows.yaml")),
            ReferenceData.load(CONFIGS.resolve("rules/reference-sample.yaml")).countries());
    private static final Deployment DEPLOYMENT = Deployment.load(CONFIGS);
    private static final Map<String, ModelScorer> SCORERS = new HashMap<>();

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private Server server;
    private ManagedChannel channel;
    private DriftMonitor drift;

    @BeforeAll
    static void loadModels() {
        for (String version : DEPLOYMENT.versions()) {
            Path directory = ROOT.resolve("samples/platform/models").resolve(version);
            SCORERS.put(version, new ModelScorer(ModelPackage.load(directory, ASSEMBLER.names()), new OnnxRunner(directory), ASSEMBLER.names()));
            SelfTest.run(SCORERS.get(version), 100);
        }
    }

    @AfterAll
    static void closeModels() {
        SCORERS.values().forEach(ModelScorer::close);
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private AnomalyDetectionServiceGrpc.AnomalyDetectionServiceBlockingStub service(Features features, Deployment deployment, Executor shadow) throws Exception {
        MicrometerScoreObserver observer = new MicrometerScoreObserver(metrics);
        drift = new DriftMonitor(deployment.champion(), new DriftWindow(SCORERS.get(deployment.champion()).model().reference(), Duration.ofHours(24)), ASSEMBLER.names(), ASSEMBLER.watched(), 2, observer);
        ScoreTransaction useCase = new ScoreTransaction(deployment, SCORERS, ASSEMBLER, (tx, names) -> features, drift, observer, shadow);
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).directExecutor().addService(new AnomalyDetectionGrpcService(useCase)).build().start();
        channel = InProcessChannelBuilder.forName(name).build();
        return AnomalyDetectionServiceGrpc.newBlockingStub(channel);
    }

    private static ScoreRequest request(boolean takeover) {
        Timestamp time = Timestamp.newBuilder().setSeconds(1_795_860_000L).build();
        EnrichedTransaction.Builder tx = EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId("t-1").setCardNumberHash("c-1").setChannel(Channel.CHANNEL_ECOMMERCE).setMarket("IN")
                        .setReceivedAt(time).setTransactionTime(time).setMerchant(MerchantRef.newBuilder().setMerchantId("m-1").setMcc(takeover ? "5732" : "5411").setCountry("IN")))
                .setBaseAmount(Money.newBuilder().setAmountMinor(takeover ? 9_000_000 : 90_000).setCurrency("INR"))
                .setProfile(ProfileSummary.newBuilder().setHomeCountry("IN").setCardAgeDays(900).setAvgAmount90DMinor(100_000).setStddevAmount90DMinor(60_000).addUsualHours(15).addUsualHours(16))
                .setDevice(DeviceEnrichment.newBuilder().setIsNewDevice(takeover).setFingerprintMatchScore(takeover ? 0.3f : 0.97f));
        tx.getIpBuilder().setIsVpn(takeover);
        return ScoreRequest.newBuilder().setTransaction(tx).build();
    }

    private static Features features(double count, double sum) {
        Map<String, Object> values = new HashMap<>(Map.of("ecom_share_90d", 0.5, "is_new_country", false, "is_new_mcc", false, "distinct_merchants_60m", 1.0, "distinct_countries_24h", 1.0, "amount_min_24h", sum / count));
        for (String n : new String[] {"1m", "5m", "10m", "30m", "60m"}) {
            values.put("txn_count_" + n, count);
        }
        for (String n : new String[] {"1h", "6h", "12h", "24h"}) {
            values.put("amount_sum_" + n, sum);
        }
        return new Features(values, Set.of());
    }

    @Test
    void separatesATakeoverFromAnOrdinaryPaymentAndExplainsIt() throws Exception {
        var service = service(features(3, 180_000), DEPLOYMENT, Runnable::run);
        ScoreResponse bad = service.score(request(true));
        assertThat(bad.getMlScore()).isGreaterThan(800);
        assertThat(bad.getTopContributionsList()).hasSize(5).allSatisfy(c -> assertThat(ASSEMBLER.names()).contains(c.getFeatureName()));
        assertThat(bad.getTopContributions(0).getContribution()).isPositive();
        assertThat(bad.getExplanationMethod()).isEqualTo("SHAP");
        assertThat(bad.getMissingFeaturesList()).isEmpty();
        stop();
        assertThat(service(features(1, 900), DEPLOYMENT, Runnable::run).score(request(false)).getMlScore()).isLessThan(100);
    }

    @Test
    void challengersWatchButAreNeverAnswered() throws Exception {
        ScoreResponse r = service(features(1, 900), DEPLOYMENT, Runnable::run).score(request(false));
        assertThat(r.getModelScoresList()).allSatisfy(m -> {
            assertThat(m.getModelVersion()).isEqualTo(DEPLOYMENT.champion());
            assertThat(m.getRole()).isEqualTo(ModelRole.MODEL_ROLE_CHAMPION);
        });
        String challenger = DEPLOYMENT.challengers().getFirst();
        assertThat(metrics.timer("model_inference", "version", challenger, "mode", "shadow").count()).isEqualTo(1);
    }

    @Test
    void dropsShadowWorkUnderLoadButNotTheAnswer() throws Exception {
        ScoreResponse r = service(features(1, 900), DEPLOYMENT, task -> {
            throw new RejectedExecutionException();
        }).score(request(false));
        assertThat(r.getModelScoresCount()).isEqualTo(3);
        assertThat(metrics.counter("model_shadow_dropped_total").count()).isEqualTo(1);
    }

    @Test
    void aCanaryDecidesForItsCards() throws Exception {
        String other = DEPLOYMENT.challengers().getFirst();
        ScoreResponse r = service(features(1, 900), new Deployment(DEPLOYMENT.champion(), other, 100, java.util.List.of(), false), Runnable::run).score(request(false));
        assertThat(r.getModelScores(0).getModelVersion()).isEqualTo(other);
    }

    @Test
    void scoresWithDefaultsWithoutTheFeatureStore() throws Exception {
        ScoreResponse r = service(Features.allUnavailable(ASSEMBLER.storeFeatures()), DEPLOYMENT, Runnable::run).score(request(true));
        assertThat(r.getMissingFeaturesList()).contains("txn_count_10m", "ecom_share_90d", "implied_speed_kmh").doesNotContain("amount_inr");
        assertThat(r.getTopContributionsCount()).isEqualTo(5);
        assertThat(metrics.counter("model_inputs_defaulted_total").count()).isEqualTo(1);
        drift.check();
        assertThat(metrics.find("model_score_ks").gauge()).as("defaults are not counted as drift").isNull();
    }

    @Test
    void reportsDrift() throws Exception {
        var service = service(features(1, 900), DEPLOYMENT, Runnable::run);
        for (int i = 0; i < 50; i++) {
            service.score(request(false));
        }
        drift.check();
        assertThat(metrics.get("model_input_psi").tag("feature", "is_ecommerce").gauge().value()).as("only online payments").isGreaterThan(0.25);
        assertThat(metrics.find("model_input_psi").tag("feature", "is_weekend").gauge()).isNull();
        assertThat(metrics.get("model_score_ks").gauge().value()).isBetween(0.1, 1.0);
    }

    @Test
    void rejectsAnIncompleteTransaction() throws Exception {
        var service = service(features(1, 900), DEPLOYMENT, Runnable::run);
        assertThatThrownBy(() -> service.score(ScoreRequest.getDefaultInstance())).hasMessageContaining("INVALID_ARGUMENT");
    }
}
