package com.shieldpay.fraud.simulation;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.util.Map;

/** One transaction of the past, what it turned out to be, and the batch features as they were on that day. */
public record LabelledTransaction(EnrichedTransaction transaction, boolean fraud, String pattern, Map<String, Object> batchFeatures) {}
