package com.shieldpay.fraud.features;

import static com.shieldpay.fraud.common.v1.Channel.CHANNEL_ATM;
import static com.shieldpay.fraud.common.v1.Channel.CHANNEL_ECOMMERCE;
import static com.shieldpay.fraud.common.v1.Channel.CHANNEL_POS;
import static com.shieldpay.fraud.features.Transactions.tx;
import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InMemoryWindowsTest {

    private final FeatureRegistry registry = FeatureRegistry.load(Path.of(System.getProperty("repo.root"), "configs/features/windows.yaml"));
    private final InMemoryWindows windows = new InMemoryWindows(registry);

    private Map<String, Object> record(EnrichedTransaction tx) {
        return windows.apply(tx, true, registry.features());
    }

    @Test
    void aBurstSeesItself() {
        for (int i = 1; i <= 6; i++) {
            assertThat(record(tx("t" + i, "c1", i, 10, CHANNEL_POS, "m1", "IN"))).containsEntry("txn_count_10m", (double) i);
        }
    }

    @Test
    void recordingTwiceCountsOnce() {
        EnrichedTransaction t = tx("t1", "c1", 0, 10, CHANNEL_POS, "m1", "IN");
        record(t);
        assertThat(record(t)).containsEntry("txn_count_10m", 1.0).containsEntry("amount_sum_24h", 10.0);
    }

    @Test
    void theWindowExcludesItsLowerBound() {
        record(tx("t1", "c1", 0, 10, CHANNEL_POS, "m1", "IN"));
        assertThat(record(tx("t2", "c1", 599, 10, CHANNEL_POS, "m1", "IN"))).containsEntry("txn_count_10m", 2.0);
        assertThat(record(tx("t3", "c1", 600, 10, CHANNEL_POS, "m1", "IN"))).containsEntry("txn_count_10m", 2.0);
    }

    @Test
    void aLateReaderSeesTheWindowAsItWas() {
        EnrichedTransaction first = tx("t1", "c1", 0, 10, CHANNEL_POS, "m1", "IN");
        record(first);
        record(tx("t2", "c1", 5, 10, CHANNEL_POS, "m2", "IN"));
        assertThat(windows.apply(first, false, registry.features())).containsEntry("txn_count_10m", 1.0);
    }

    @Test
    void streamsKeepOnlyWhatTheirFilterAccepts() {
        record(tx("t1", "c1", 0, 5000, CHANNEL_ATM, "m1", "IN"));
        record(tx("t2", "c1", 60, 5000, CHANNEL_ATM, "m2", "TH"));
        record(tx("t3", "c1", 90, 5000, CHANNEL_POS, "m3", "SG"));
        assertThat(record(tx("t4", "c1", 120, 5000, CHANNEL_ATM, "m4", "RU"))).containsEntry("atm_distinct_countries_60m", 3.0);
    }

    @Test
    void enumerationAtAMerchantCountsCardsAndIgnoresNormalPayments() {
        for (int i = 0; i < 40; i++) {
            record(tx("low" + i, "card" + i, i, 1, CHANNEL_ECOMMERCE, "shop", "IN"));
            record(tx("normal" + i, "other" + i, i, 900, CHANNEL_ECOMMERCE, "shop", "IN"));
        }
        assertThat(record(tx("last", "card-x", 41, 1, CHANNEL_ECOMMERCE, "shop", "IN"))).containsEntry("merchant_low_value_cards_10m", 41.0);
    }

    @Test
    void previousDescribesTheTransactionBefore() {
        Map<String, Object> first = record(tx("t1", "c1", 0, 10, CHANNEL_POS, "m1", "IN"));
        assertThat(first).doesNotContainKeys("prev_present_country", "prev_present_age_s");
        assertThat(record(tx("t2", "c1", 1800, 10, CHANNEL_POS, "m2", "US")))
                .containsEntry("prev_present_country", "IN").containsEntry("prev_present_age_s", 1800.0);
    }

    @Test
    void anUnknownAmountIsCountedButNotSummed() {
        record(tx("t1", "c1", 0, 10, CHANNEL_POS, "m1", "IN"));
        EnrichedTransaction unknown = tx("t2", "c1", 1, 0, CHANNEL_POS, "m1", "IN").toBuilder().clearBaseAmount().build();
        assertThat(record(unknown)).containsEntry("txn_count_10m", 2.0).containsEntry("amount_sum_24h", 10.0).containsEntry("amount_min_24h", 10.0);
    }

    @Test
    void theCapKeepsTheNewestEntries() {
        for (int i = 0; i < 700; i++) {
            record(tx("t" + i, "c1", i / 10, 10, CHANNEL_POS, "m1", "IN"));
        }
        assertThat(record(tx("last", "c1", 71, 10, CHANNEL_POS, "m1", "IN"))).containsEntry("txn_count_10m", 500.0);
    }
}
