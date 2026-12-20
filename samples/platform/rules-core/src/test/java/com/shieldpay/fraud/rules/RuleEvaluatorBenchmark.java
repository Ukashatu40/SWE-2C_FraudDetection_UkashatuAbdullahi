package com.shieldpay.fraud.rules;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/** Cost of evaluating the active rule set once the features are there. Run with samples/platform/benchmark.sh. */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(2)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class RuleEvaluatorBenchmark {

    private final RuleEvaluator evaluator = new RuleEvaluator(5_000_000, (rule, result, nanos) -> { });
    private final Map<String, Object> quiet = Sample.features();
    private final Map<String, Object> suspicious = Sample.features();
    private final EnrichedTransaction ordinary = Sample.transaction().build();
    private final EnrichedTransaction attack;

    public RuleEvaluatorBenchmark() {
        suspicious.putAll(Map.of("txn_count_10m", 9.0, "distinct_merchants_30m", 7.0, "device_distinct_cards_60m", 6.0, "amount_min_24h", 1.0));
        EnrichedTransaction.Builder b = Sample.transaction();
        b.getCoreBuilder().getMerchantBuilder().setMcc("5732");
        b.getBaseAmountBuilder().setAmountMinor(9_000_000);
        b.getDeviceBuilder().setIsNewDevice(true).setBrowser("HeadlessChrome/140");
        attack = b.build();
    }

    @Benchmark
    public Outcome nothingTriggers() {
        return evaluator.evaluate(Sample.RULES.active(), new Facts(ordinary, quiet, Set.of(), Sample.REFERENCE), false);
    }

    @Benchmark
    public Outcome manyRulesTrigger() {
        return evaluator.evaluate(Sample.RULES.active(), new Facts(attack, suspicious, Set.of(), Sample.REFERENCE), false);
    }
}
