package com.shieldpay.fraud.probe.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.time.Instant;
import java.util.List;

/** A known attack, or an honest payment as control. The answer to its last payment counts. */
public interface Scenario {

    String id();

    boolean fraud();

    /** The payments of one round, in order, with ids that no other round uses. */
    List<EnrichedTransaction> payments(String round, Instant now);
}
