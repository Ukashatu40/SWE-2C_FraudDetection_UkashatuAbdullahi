package com.shieldpay.fraud.ingestion.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.RiskDecision;
import java.util.Optional;

/** risk-scoring. Empty when it does not answer in time. */
public interface Scoring {

    Optional<RiskDecision> decide(EnrichedTransaction tx);
}
