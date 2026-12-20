package com.shieldpay.fraud.rules;

import static com.shieldpay.fraud.common.v1.Channel.CHANNEL_ATM;
import static com.shieldpay.fraud.common.v1.Channel.CHANNEL_POS;
import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Each of the 20 rules: one transaction that triggers it and one just under the limit that does not. */
class CatalogueTest {

    private static Consumer<EnrichedTransaction.Builder> tx(Consumer<EnrichedTransaction.Builder> c) {
        return c;
    }

    private static Consumer<EnrichedTransaction.Builder> amount(double inr) {
        return t -> t.getBaseAmountBuilder().setAmountMinor(Math.round(inr * 100));
    }

    private static Consumer<EnrichedTransaction.Builder> mcc(String mcc) {
        return t -> t.getCoreBuilder().getMerchantBuilder().setMcc(mcc);
    }

    private static Arguments rule(String id, Consumer<EnrichedTransaction.Builder> hit, Map<String, Object> hitFeatures, Consumer<EnrichedTransaction.Builder> miss, Map<String, Object> missFeatures) {
        return Arguments.of(id, hit, hitFeatures, miss, missFeatures);
    }

    static Stream<Arguments> cases() {
        Consumer<EnrichedTransaction.Builder> none = t -> { };
        Consumer<EnrichedTransaction.Builder> atm = t -> t.getCoreBuilder().setChannel(CHANNEL_ATM);
        Consumer<EnrichedTransaction.Builder> pos = t -> t.getCoreBuilder().setChannel(CHANNEL_POS);
        Consumer<EnrichedTransaction.Builder> abroad = t -> {
            t.getCoreBuilder().getMerchantBuilder().setCountry("US");
            t.getCardBuilder().setIsInternational(true);
        };
        // 03:00 in India
        Consumer<EnrichedTransaction.Builder> night = t -> t.getCoreBuilder().getTransactionTimeBuilder().setSeconds(java.time.Instant.parse("2026-12-27T21:30:00Z").getEpochSecond());
        Consumer<EnrichedTransaction.Builder> newDevice = t -> t.getDeviceBuilder().setIsNewDevice(true);
        return Stream.of(
                rule("WL-001", tx(t -> t.getCoreBuilder().setCardNumberHash("sample-card-confirmed")), Map.of(), tx(t -> t.getCoreBuilder().setCardNumberHash("sample-card-exposed")), Map.of()),
                rule("WL-002", tx(t -> t.getIpBuilder().setIpHash("ip-listed-1")), Map.of(), none, Map.of()),
                rule("VEL-001", none, Map.of("txn_count_10m", 6.0), none, Map.of("txn_count_10m", 5.0)),
                rule("VEL-002", none, Map.of("distinct_merchants_30m", 5.0), none, Map.of("distinct_merchants_30m", 4.0)),
                rule("VEL-003", none, Map.of("amount_sum_24h", 1_000_001.0), tx(t -> t.getCardBuilder().setProductType("CORPORATE")), Map.of("amount_sum_24h", 1_000_001.0)),
                rule("VEL-004", none, Map.of("device_distinct_cards_60m", 4.0), none, Map.of("device_distinct_cards_60m", 3.0)),
                rule("VEL-005", amount(100), Map.of("merchant_low_value_cards_10m", 31.0), amount(101), Map.of("merchant_low_value_cards_10m", 31.0)),
                rule("AMT-001", amount(500_001), Map.of(), amount(500_000), Map.of()),
                rule("AMT-002", abroad.andThen(amount(100_001)), Map.of(), amount(100_001), Map.of()),
                rule("AMT-003", amount(9_000), Map.of(), amount(8_700), Map.of()),
                rule("GEO-001", pos.andThen(abroad), Map.of(), pos.andThen(abroad), Map.of("prev_present_age_s", 72_000.0)),
                rule("GEO-002", atm, Map.of("atm_distinct_countries_60m", 3.0), atm, Map.of("atm_distinct_countries_60m", 2.0)),
                rule("GEO-003", tx(t -> t.getCoreBuilder().getMerchantBuilder().setCountry("XB")), Map.of("is_new_country", true), abroad, Map.of("is_new_country", true)),
                rule("MCC-001", mcc("6051"), Map.of("is_new_mcc", true), mcc("6051"), Map.of()),
                rule("MCC-002", tx(t -> t.getProfileBuilder().setCardAgeDays(119)), Map.of("cash_like_sum_24h", 200_001.0), none, Map.of("cash_like_sum_24h", 200_001.0)),
                rule("MCC-003", mcc("5732").andThen(amount(25_000)), Map.of("amount_min_24h", 1.0), mcc("5732").andThen(amount(25_000)), Map.of()),
                rule("BEH-001", night.andThen(amount(5_500)), Map.of(), amount(5_500), Map.of()),
                rule("BEH-002", none, Map.of("ecom_share_90d", 0.05, "ecom_count_24h", 4.0), none, Map.of("ecom_count_24h", 4.0)),
                rule("DEV-001", newDevice.andThen(amount(6_100)), Map.of(), newDevice, Map.of()),
                rule("DEV-002", newDevice.andThen(amount(6_100)).andThen(t -> t.getDeviceBuilder().setBrowser("HeadlessChrome/140")), Map.of(),
                        tx(t -> t.getIpBuilder().setIsVpn(true)), Map.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void triggersAboveItsLimitAndNotBelow(String id, Consumer<EnrichedTransaction.Builder> hit, Map<String, Object> hitFeatures, Consumer<EnrichedTransaction.Builder> miss, Map<String, Object> missFeatures) {
        assertThat(Sample.ids(Sample.evaluate(hit, hitFeatures))).contains(id);
        assertThat(Sample.ids(Sample.evaluate(miss, missFeatures))).doesNotContain(id);
    }

    @Test
    void everyRuleHasACase() {
        List<String> covered = cases().map(a -> (String) a.get()[0]).sorted().toList();
        List<String> rules = Stream.concat(Sample.RULES.active().stream(), Sample.RULES.shadow().stream()).map(Rule::id).sorted().toList();
        assertThat(covered).isEqualTo(rules).hasSize(20);
    }

    @Test
    void anOrdinaryTransactionTriggersNothing() {
        Outcome o = Sample.evaluate(t -> { }, Map.of());
        assertThat(o.results()).isEmpty();
        assertThat(o.score()).isZero();
        assertThat(o.undecided()).isEmpty();
        assertThat(o.degraded()).isFalse();
    }
}
