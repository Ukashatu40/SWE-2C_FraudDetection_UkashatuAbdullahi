package com.shieldpay.fraud.risk;

import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import java.util.Optional;

/** What the engines said. Empty means that an engine did not answer in time. */
public record Signals(Optional<EvaluateResponse> rules, Optional<ScoreResponse> ml, Optional<AnalyseRelationshipsResponse> graph) {}
