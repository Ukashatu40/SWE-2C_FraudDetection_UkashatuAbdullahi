package com.shieldpay.fraud.rules;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.CardEnrichment;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.DeviceEnrichment;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.EntryMode;
import com.shieldpay.fraud.common.v1.IpEnrichment;
import com.shieldpay.fraud.common.v1.MerchantRef;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** A quiet, ordinary transaction that no rule should object to. Tests change one thing at a time. */
final class Sample {

    static final Path ROOT = Path.of(System.getProperty("repo.root", "../../.."));
    static final FeatureRegistry REGISTRY = FeatureRegistry.load(ROOT.resolve("configs/features/windows.yaml"));
    static final ReferenceData REFERENCE = ReferenceData.load(ROOT.resolve("configs/rules/reference-sample.yaml"));
    static final RuleCompiler COMPILER = new RuleCompiler(ROOT.resolve("configs/rules/rule.schema.json"), REGISTRY);
    static final RuleSet RULES = RuleSetFiles.load(ROOT.resolve("configs/rules"), COMPILER);

    private Sample() {}

    static EnrichedTransaction.Builder transaction() {
        // 14:30 in India
        Timestamp time = Timestamp.newBuilder().setSeconds(Instant.parse("2026-12-28T09:00:00Z").getEpochSecond()).build();
        return EnrichedTransaction.newBuilder()
                .setCore(TransactionCore.newBuilder().setTransactionId("t-1").setCardNumberHash("card-1").setChannel(Channel.CHANNEL_ECOMMERCE).setEntryMode(EntryMode.ENTRY_MODE_ONLINE)
                        .setMarket("IN").setTransactionTime(time).setReceivedAt(time).setDeviceFingerprintHash("dev-1")
                        .setMerchant(MerchantRef.newBuilder().setMerchantId("m-1").setMcc("5411").setCountry("IN")))
                .setProfile(ProfileSummary.newBuilder().setHomeCountry("IN").setAvgAmount90DMinor(180_000).setStddevAmount90DMinor(140_000).addAllUsualHours(List.of(9, 14, 19)).setCardAgeDays(410))
                .setDevice(DeviceEnrichment.newBuilder().setFingerprintMatchScore(0.98f).setBrowser("Chrome"))
                .setIp(IpEnrichment.newBuilder().setIpHash("ip-1").setCountry("IN"))
                .setCard(CardEnrichment.newBuilder().setProductType("PLATINUM").setNetwork("RUPAY").setIssuingCountry("IN"))
                .setBaseAmount(Money.newBuilder().setAmountMinor(200_000).setCurrency("INR"));
    }

    static Map<String, Object> features() {
        Map<String, Object> f = new HashMap<>();
        for (var x : REGISTRY.features()) {
            f.put(x.name(), 1.0);
        }
        f.put("amount_sum_24h", 2000.0);
        f.put("amount_min_24h", 2000.0);
        f.put("cash_like_sum_24h", 0.0);
        f.put("prev_present_country", "IN");
        f.put("prev_present_age_s", 7200.0);
        f.put("is_new_country", false);
        f.put("is_new_mcc", false);
        f.put("ecom_share_90d", 0.5);
        return f;
    }

    static Outcome evaluate(Consumer<EnrichedTransaction.Builder> change, Map<String, Object> changedFeatures) {
        EnrichedTransaction.Builder tx = transaction();
        change.accept(tx);
        Map<String, Object> features = features();
        changedFeatures.forEach((k, v) -> {
            if (v == null) {
                features.remove(k);
            } else {
                features.put(k, v);
            }
        });
        List<Rule> all = java.util.stream.Stream.concat(RULES.active().stream(), RULES.shadow().stream()).sorted(Rule.ORDER).toList();
        return evaluator().evaluate(all, new Facts(tx.build(), features, Set.of(), REFERENCE), false);
    }

    static RuleEvaluator evaluator() {
        return new RuleEvaluator(Long.MAX_VALUE, (rule, truth, nanos) -> { });
    }

    static List<String> ids(Outcome outcome) {
        return outcome.results().stream().map(r -> r.getRuleId()).toList();
    }
}
