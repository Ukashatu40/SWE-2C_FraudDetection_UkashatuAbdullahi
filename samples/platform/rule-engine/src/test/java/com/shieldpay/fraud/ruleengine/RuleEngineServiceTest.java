package com.shieldpay.fraud.ruleengine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.MerchantRef;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.ruleengine.adapter.in.grpc.RuleEngineGrpcService;
import com.shieldpay.fraud.ruleengine.adapter.out.featurestore.FeatureStoreClient;
import com.shieldpay.fraud.ruleengine.adapter.out.metrics.MicrometerObserver;
import com.shieldpay.fraud.ruleengine.application.EvaluateTransaction;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleSet;
import com.shieldpay.fraud.rules.RuleSetFiles;
import com.shieldpay.fraud.rules.RuleSetHolder;
import com.shieldpay.fraud.services.v1.EvaluateRequest;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.FeatureStoreServiceGrpc;
import com.shieldpay.fraud.services.v1.FeatureValue;
import com.shieldpay.fraud.services.v1.GetFeaturesRequest;
import com.shieldpay.fraud.services.v1.GetFeaturesResponse;
import com.shieldpay.fraud.services.v1.RuleEngineServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

class RuleEngineServiceTest {

    private static final Path CONFIGS = Path.of(System.getProperty("repo.root"), "configs");
    private static final RuleSet RULES = RuleSetFiles.load(CONFIGS.resolve("rules"),
            new RuleCompiler(CONFIGS.resolve("rules/rule.schema.json"), FeatureRegistry.load(CONFIGS.resolve("features/windows.yaml"))));

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ExecutorService shadow = Executors.newSingleThreadExecutor();
    private final List<AutoCloseable> open = new ArrayList<>();
    private volatile GetFeaturesRequest lastRequest;
    private volatile BiConsumer<GetFeaturesRequest, StreamObserver<GetFeaturesResponse>> store;
    private RuleEngineServiceGrpc.RuleEngineServiceBlockingStub engine;

    @BeforeEach
    void start() throws Exception {
        ManagedChannel features = serve("features", new FeatureStoreServiceGrpc.FeatureStoreServiceImplBase() {
            @Override
            public void getFeatures(GetFeaturesRequest request, StreamObserver<GetFeaturesResponse> observer) {
                lastRequest = request;
                store.accept(request, observer);
            }
        });
        ReferenceData reference = ReferenceData.load(CONFIGS.resolve("rules/reference-sample.yaml"));
        engine = RuleEngineServiceGrpc.newBlockingStub(serve("engine", new RuleEngineGrpcService(new EvaluateTransaction(new RuleSetHolder(RULES), reference,
                new FeatureStoreClient(features, Duration.ofMillis(300), metrics), new MicrometerObserver(metrics), shadow, Duration.ofSeconds(5)))));
    }

    private ManagedChannel serve(String name, io.grpc.BindableService service) throws Exception {
        String unique = name + "-" + System.identityHashCode(this);
        Server server = InProcessServerBuilder.forName(unique).addService(service).build().start();
        ManagedChannel channel = InProcessChannelBuilder.forName(unique).build();
        open.add(channel::shutdownNow);
        open.add(server::shutdownNow);
        return channel;
    }

    @AfterEach
    void stop() throws Exception {
        for (AutoCloseable c : open) {
            c.close();
        }
        shadow.shutdownNow();
    }

    private static EnrichedTransaction tx(String card) {
        Timestamp time = Timestamp.newBuilder().setSeconds(1_798_448_400L).build();
        return EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId("t-1").setCardNumberHash(card).setChannel(Channel.CHANNEL_ECOMMERCE).setMarket("IN")
                        .setReceivedAt(time).setTransactionTime(time).setMerchant(MerchantRef.newBuilder().setMerchantId("m-1").setMcc("5411").setCountry("IN")))
                .setBaseAmount(Money.newBuilder().setAmountMinor(50_000).setCurrency("INR")).build();
    }

    private EvaluateResponse evaluate(EnrichedTransaction tx) {
        return engine.evaluate(EvaluateRequest.newBuilder().setTransaction(tx).build());
    }

    private static void answer(StreamObserver<GetFeaturesResponse> observer, String name, double value) {
        observer.onNext(GetFeaturesResponse.newBuilder().putFeatures(name, FeatureValue.newBuilder().setDoubleValue(value).build()).build());
        observer.onCompleted();
    }

    @Test
    void usesTheFeaturesAndAsksToRecordTheTransaction() {
        store = (request, observer) -> answer(observer, "txn_count_10m", 8);
        EvaluateResponse r = evaluate(tx("c"));
        assertThat(r.getResultsList()).extracting("ruleId").containsExactly("VEL-001");
        assertThat(r.getRuleScore()).isEqualTo(250);
        assertThat(r.getDegraded()).isFalse();
        assertThat(r.getRuleSetVersion()).isEqualTo(RULES.version());
        assertThat(lastRequest.getRecordTransaction()).isTrue();
        assertThat(lastRequest.getTransaction().getCore().getTransactionId()).isEqualTo("t-1");
        assertThat(lastRequest.getFeatureNamesList()).contains("txn_count_10m", "prev_present_country").doesNotHaveDuplicates();
    }

    @Test
    void answersWithoutTheFeatureStore() {
        store = (request, observer) -> observer.onError(Status.UNAVAILABLE.asRuntimeException());
        EvaluateResponse r = evaluate(tx("c"));
        assertThat(r.getDegraded()).isTrue();
        assertThat(r.getMissingFeaturesList()).contains("txn_count_10m");
        assertThat(r.getResultsList()).isEmpty();
        assertThat(evaluate(tx("sample-card-confirmed")).getBlockRequested()).as("the watchlist does not need features").isTrue();
        assertThat(metrics.counter("feature_store_failures_total", "status", "UNAVAILABLE").count()).isEqualTo(2);
    }

    @Test
    void doesNotWaitForASlowFeatureStore() {
        store = (request, observer) -> { };
        long start = System.nanoTime();
        assertThat(evaluate(tx("c")).getDegraded()).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(250), Duration.ofSeconds(3));
    }

    @Test
    void shadowRulesAreMeasuredButNeverAnswered() throws Exception {
        store = (request, observer) -> {
            observer.onNext(GetFeaturesResponse.newBuilder().putFeatures("ecom_count_24h", FeatureValue.newBuilder().setDoubleValue(9).build())
                    .putFeatures("ecom_share_90d", FeatureValue.newBuilder().setDoubleValue(0.01).build()).build());
            observer.onCompleted();
        };
        EvaluateResponse r = evaluate(tx("c"));
        assertThat(r.getResultsList()).isEmpty();
        assertThat(r.getRuleScore()).isZero();
        shadow.shutdown();
        assertThat(shadow.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        assertThat(metrics.timer("rule_evaluation", "rule", "BEH-002", "version", "1", "mode", "shadow", "result", "TRUE").count()).isEqualTo(1);
    }

    @Test
    void rejectsAnIncompleteTransaction() {
        assertThatThrownBy(() -> evaluate(EnrichedTransaction.getDefaultInstance())).hasMessageContaining("INVALID_ARGUMENT");
    }

    @Test
    void theDeadlineIsTheOneInTheServicePolicies() throws Exception {
        YAMLMapper yaml = new YAMLMapper();
        JsonNode policies = yaml.readTree(Files.readString(CONFIGS.resolve("grpc/service-policies.yaml")));
        String configured = yaml.readTree(getClass().getResourceAsStream("/application.yaml")).at("/rule-engine/feature-store/deadline").asString();
        JsonNode policy = policies.findParents("rpc").stream().filter(p -> p.get("rpc").asString().endsWith("FeatureStoreService/GetFeatures")).findFirst().orElseThrow();
        assertThat(configured).isEqualTo(policy.get("deadline_ms").asInt() + "ms");
    }
}
