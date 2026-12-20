package com.shieldpay.fraud.graph;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Port for the questions on the decision path. Each call is one bounded read. */
public interface GraphReader {

    record Match(String templateId, int size) {}

    List<Neighbour> neighbours(EnrichedTransaction tx);

    List<Match> templates(EnrichedTransaction tx);

    /** Time of the newest event in the graph. Empty for an empty graph. */
    Optional<Instant> asOf();
}
