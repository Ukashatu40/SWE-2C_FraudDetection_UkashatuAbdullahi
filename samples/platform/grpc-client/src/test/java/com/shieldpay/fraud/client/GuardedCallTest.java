package com.shieldpay.fraud.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.services.v1.AnomalyDetectionServiceGrpc;
import com.shieldpay.fraud.services.v1.ScoreRequest;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GuardedCallTest {

    private static final ServicePolicies REAL = ServicePolicies.load(Path.of(System.getProperty("repo.root"), "configs"));
    private static final String METHOD = "fraud.services.v1.AnomalyDetectionService/Score";

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final AtomicInteger arrived = new AtomicInteger();
    private volatile Consumer<StreamObserver<ScoreResponse>> behaviour = GuardedCallTest::answer;
    private Server server;
    private ManagedChannel channel;

    private static void answer(StreamObserver<ScoreResponse> o) {
        o.onNext(ScoreResponse.newBuilder().setMlScore(7).build());
        o.onCompleted();
    }

    @BeforeEach
    void start() throws Exception {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).addService(new AnomalyDetectionServiceGrpc.AnomalyDetectionServiceImplBase() {
            @Override
            public void score(ScoreRequest request, StreamObserver<ScoreResponse> observer) {
                arrived.incrementAndGet();
                behaviour.accept(observer);
            }
        }).build().start();
        channel = InProcessChannelBuilder.forName(name).enableRetry().defaultServiceConfig(REAL.serviceConfig(AnomalyDetectionServiceGrpc.getScoreMethod())).build();
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private GuardedCall<ScoreRequest, ScoreResponse> call(Duration open) {
        ServicePolicies.Breaker b = REAL.breaker();
        return new GuardedCall<>(channel, AnomalyDetectionServiceGrpc.getScoreMethod(), new ServicePolicies(Map.of(METHOD, new ServicePolicies.Policy(Duration.ofMillis(300), 2, 2, 10, 2)),
                new ServicePolicies.Breaker(b.windowSeconds(), b.failureRatePercent(), b.minimumCalls(), open, 2)), metrics);
    }

    @Test
    void readsThePolicies() {
        ServicePolicies.Policy p = REAL.of(AnomalyDetectionServiceGrpc.getScoreMethod());
        assertThat(p.deadline()).isEqualTo(Duration.ofMillis(25));
        assertThat(p.attempts()).isEqualTo(2);
        assertThat(REAL.breaker()).isEqualTo(new ServicePolicies.Breaker(10, 50, 20, Duration.ofSeconds(5), 10));
    }

    @Test
    void opensAfterHalfOfTheCallsFailAndRecovers() throws Exception {
        var call = call(Duration.ofMillis(200));
        behaviour = o -> o.onError(Status.INTERNAL.asRuntimeException());
        for (int i = 0; i < 20; i++) {
            assertThat(call.call(ScoreRequest.getDefaultInstance())).isEmpty();
        }
        assertThat(arrived).hasValue(20);
        assertThat(call.call(ScoreRequest.getDefaultInstance())).isEmpty();
        assertThat(arrived).as("an open circuit does not call the sick service").hasValue(20);
        assertThat(metrics.get("circuit_breaker_open").gauge().value()).isEqualTo(1);
        assertThat(metrics.counter("service_calls_failed_total", "call", "Score", "reason", "CIRCUIT_OPEN").count()).isEqualTo(1);
        behaviour = GuardedCallTest::answer;
        Thread.sleep(250);
        assertThat(call.call(ScoreRequest.getDefaultInstance())).isPresent();
        assertThat(call.call(ScoreRequest.getDefaultInstance())).isPresent();
        assertThat(metrics.get("circuit_breaker_open").gauge().value()).isZero();
    }

    @Test
    void ourOwnMistakesDoNotOpenTheCircuit() {
        var call = call(Duration.ofSeconds(5));
        behaviour = o -> o.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        for (int i = 0; i < 40; i++) {
            call.call(ScoreRequest.getDefaultInstance());
        }
        assertThat(arrived).hasValue(40);
    }

    @Test
    void repeatsOnceWhenTheServiceIsUnavailableButNotAfterATimeout() {
        var call = call(Duration.ofSeconds(5));
        behaviour = o -> {
            if (arrived.get() == 1) {
                o.onError(Status.UNAVAILABLE.asRuntimeException());
            } else {
                answer(o);
            }
        };
        assertThat(call.call(ScoreRequest.getDefaultInstance())).isPresent();
        assertThat(arrived).hasValue(2);
        behaviour = o -> { };
        assertThat(call.call(ScoreRequest.getDefaultInstance())).isEmpty();
        assertThat(arrived).hasValue(3);
    }
}
