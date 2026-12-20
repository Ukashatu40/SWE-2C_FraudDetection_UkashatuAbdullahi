package com.shieldpay.fraud.ruleengine.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.util.Map;
import java.util.Set;

/** Port to the feature store. */
public interface FeatureReader {

    /** {@code unavailable} could not be read. A feature that is in neither part has no value. */
    record Features(Map<String, Object> values, Set<String> unavailable) {

        public static Features allUnavailable(Set<String> names) {
            return new Features(Map.of(), names);
        }
    }

    /** Records the transaction in its windows, then reads them. Never throws: a failure makes features unavailable. */
    Features recordAndRead(EnrichedTransaction tx, Set<String> names);
}
