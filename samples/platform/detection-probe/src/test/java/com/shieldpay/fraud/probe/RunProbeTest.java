package com.shieldpay.fraud.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.probe.adapter.out.metrics.MicrometerProbeObserver;
import com.shieldpay.fraud.probe.adapter.out.scenarios.ScenarioFile;
import com.shieldpay.fraud.probe.application.Decisions;
import com.shieldpay.fraud.probe.application.RunProbe;
import com.shieldpay.fraud.probe.application.Scenario;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RunProbeTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final List<Scenario> SCENARIOS = ScenarioFile.load(Path.of("../../../configs")).scenarios();

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    private void round(Decisions platform) {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        new RunProbe(SCENARIOS, platform, new MicrometerProbeObserver(metrics, clock), clock).run();
    }

    private List<Double> correct(boolean fraud) {
        return metrics.get("detection_probe_correct").tag("fraud", Boolean.toString(fraud)).gauges().stream().map(g -> g.value()).toList();
    }

    @Test
    void aPlatformThatApprovesEverythingFailsOnEveryAttack() {
        round(p -> Optional.of(DecisionAction.DECISION_ACTION_AUTO_APPROVE));
        assertThat(correct(true)).hasSize(6).containsOnly(0.0);
        assertThat(correct(false)).containsOnly(1.0);
        assertThat(metrics.get("detection_probe_finished_timestamp_seconds").gauge().value()).isEqualTo(NOW.getEpochSecond());
    }

    /** Micrometer holds the object of a gauge weakly unless told otherwise; nothing else here keeps the observer. */
    @Test
    void theValuesSurviveAGarbageCollection() throws InterruptedException {
        round(p -> Optional.of(DecisionAction.DECISION_ACTION_AUTO_DECLINE));
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertThat(correct(true)).hasSize(6).containsOnly(1.0);
        assertThat(correct(false)).containsOnly(0.0);
    }

    /** Without the honest payment this platform would look perfect. */
    @Test
    void aPlatformThatDeclinesEverythingFailsOnTheHonestPayment() {
        round(p -> Optional.of(DecisionAction.DECISION_ACTION_AUTO_DECLINE));
        assertThat(correct(true)).containsOnly(1.0);
        assertThat(correct(false)).containsOnly(0.0);
    }

    @Test
    void noAnswerIsNotAMissedAttack() {
        round(p -> Optional.empty());
        assertThat(correct(true)).allMatch(v -> Double.isNaN(v));
    }

    @Test
    void aLostCallIsRepeatedWithTheSamePayment() {
        List<String> asked = new ArrayList<>();
        round(p -> {
            asked.add(p.getCore().getTransactionId());
            return asked.size() % 2 == 1 ? Optional.empty() : Optional.of(DecisionAction.DECISION_ACTION_STEP_UP_AUTH);
        });
        assertThat(correct(true)).containsOnly(1.0);
        assertThat(new HashSet<>(asked)).hasSize(asked.size() / 2);
    }

    @Test
    void everyRoundUsesItsOwnIdsAndTheTimesRise() {
        for (Scenario s : SCENARIOS) {
            List<EnrichedTransaction> first = s.payments("a", NOW), second = s.payments("b", NOW);
            assertThat(first).extracting(p -> p.getCore().getTransactionId()).doesNotHaveDuplicates().doesNotContainAnyElementsOf(second.stream().map(p -> p.getCore().getTransactionId()).toList());
            assertThat(first).extracting(p -> p.getCore().getReceivedAt().getSeconds()).isSorted().endsWith(NOW.getEpochSecond());
            assertThat(first.toString()).doesNotContain("{round}", "{scenario}", "{step}");
        }
    }

    @Test
    void aProbeWithoutAnHonestPaymentIsRefused() {
        assertThatThrownBy(() -> new RunProbe(SCENARIOS.stream().filter(Scenario::fraud).toList(), p -> Optional.empty(), null, Clock.systemUTC())).hasMessageContaining("honest payment");
    }
}
