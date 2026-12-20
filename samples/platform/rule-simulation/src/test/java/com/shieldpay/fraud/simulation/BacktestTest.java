package com.shieldpay.fraud.simulation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleCompiler;
import com.shieldpay.fraud.rules.RuleSet;
import com.shieldpay.fraud.rules.RuleSetFiles;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BacktestTest {

    private static final Path CONFIGS = Path.of(System.getProperty("repo.root"), "configs");
    private static final FeatureRegistry REGISTRY = FeatureRegistry.load(CONFIGS.resolve("features/windows.yaml"));
    private static final RuleSet RULES = RuleSetFiles.load(CONFIGS.resolve("rules"), new RuleCompiler(CONFIGS.resolve("rules/rule.schema.json"), REGISTRY));
    private static final long T0 = 1_798_448_400L;

    private final Backtest backtest = new Backtest(REGISTRY, ReferenceData.load(CONFIGS.resolve("rules/reference-sample.yaml")), RULES);

    private static LabelledTransaction tx(String id, String card, long second, long inr, boolean fraud) {
        Timestamp time = Timestamp.newBuilder().setSeconds(T0 + second).build();
        return new LabelledTransaction(EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId(id).setCardNumberHash(card).setChannel(Channel.CHANNEL_POS)
                .setReceivedAt(time).setTransactionTime(time)).setBaseAmount(Money.newBuilder().setAmountMinor(inr * 100)).build(), fraud, fraud ? "spree" : "", Map.of());
    }

    @Test
    void countsWhatTheRulesFound() {
        List<LabelledTransaction> history = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            history.add(tx("f" + i, "stolen", i * 10, 1000, true));
        }
        for (int i = 0; i < 6; i++) {
            history.add(tx("g" + i, "shopper", 100 + i * 10, 500, false));
        }
        history.add(tx("quiet", "other", 400, 500, false));
        BacktestResult r = backtest.run(history, 0);
        // VEL-001 needs six transactions in ten minutes: f5, f6, f7 and g5.
        assertThat(r.evaluated).isEqualTo(15);
        assertThat(r.truePositives).isEqualTo(3);
        assertThat(r.falsePositives).isEqualTo(1);
        assertThat(r.detectionRate()).isEqualTo(3 / 8.0);
        assertThat(r.falsePositiveRate()).isEqualTo(1 / 7.0);
        assertThat(r.byRule.get("VEL-001").onlyThisRule).isEqualTo(3);
        assertThat(r.challengedLegitimate).as("VEL-001 asks the customer nothing").isZero();
    }

    @Test
    void theWarmUpFillsTheWindowsButIsNotCounted() {
        List<LabelledTransaction> history = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            history.add(tx("t" + i, "c", i == 0 ? 0 : 86_400 - 60 + i * 20, 1000, true));
        }
        history.add(tx("last", "c", 86_400 + 70, 1000, true));
        BacktestResult r = backtest.run(history, 1);
        assertThat(r.evaluated).isEqualTo(4);
        assertThat(r.truePositives).as("the sixth transaction within ten minutes").isEqualTo(1);
    }

    @Test
    void refusesHistoryThatIsOutOfOrder() {
        List<LabelledTransaction> history = new ArrayList<>(List.of(tx("a", "c", 0, 1, false), tx("b", "c", 9, 1, false)));
        Collections.reverse(history);
        assertThatThrownBy(() -> backtest.run(history, 0)).hasMessageContaining("order of receipt");
    }
}
