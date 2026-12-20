package com.shieldpay.fraud.riskscoring.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import java.util.Optional;

/** Port to the three engines. Empty means: no answer in time, use the fallback. */
public interface Engines {

    Optional<EvaluateResponse> rules(EnrichedTransaction tx);

    Optional<ScoreResponse> ml(EnrichedTransaction tx);

    Optional<AnalyseRelationshipsResponse> graph(EnrichedTransaction tx);
}
