package com.shieldpay.fraud.ingestion.application;

import com.shieldpay.fraud.card.CardIdentity;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.RiskDecision;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** The record of payments. Each method is one transaction: the payment and its events are stored together or not at all. */
public interface Ledger {

    /** A payment that is about to be stored. core: the payment without card reference. contentHashes: with every key, the current one first. */
    record Intake(String clientId, List<String> contentHashes, TransactionCore core, String ipAddress, CardIdentity.Candidates card) {}

    /** The stored answer. */
    record Decision(String action, int riskScore, Instant decidedAt) {}

    /** core: as stored, also if it was stored by an earlier attempt. decision: present if the payment was decided before. */
    record Accepted(TransactionCore core, Optional<Decision> decision) {}

    /**
     * Stores the payment and the event of its arrival. A reference that the client has used before returns the stored
     * payment; with other content it is {@link Refused}.
     */
    Accepted accept(Intake intake);

    /** Stores the decision and the enriched event. If another attempt was faster, its decision is returned. */
    Decision decide(EnrichedTransaction tx, RiskDecision decision, Function<RiskDecision, Decision> summary);
}
