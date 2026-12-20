package com.shieldpay.fraud.rules;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Everything one evaluation can look at. Values are Double, String or Boolean, and null means missing.
 *
 * <p>Missing has two causes that must not be confused. A card used for the first time has no previous transaction,
 * which is normal. A feature in {@code unavailable} could not be read, which makes the result degraded.
 */
public final class Facts {

    final EnrichedTransaction tx;
    final Map<String, Object> features;
    final Set<String> unavailable;
    final ReferenceData reference;
    final Set<String> triggered = new HashSet<>();

    public Facts(EnrichedTransaction tx, Map<String, Object> features, Set<String> unavailable, ReferenceData reference) {
        this.tx = tx;
        this.features = features;
        this.unavailable = unavailable;
        this.reference = reference;
    }
}
