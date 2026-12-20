package com.shieldpay.fraud.graphanalysis.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.graph.CommunityRules;
import com.shieldpay.fraud.graph.GraphMaintenance;
import com.shieldpay.fraud.graph.GraphMaintenance.Edge;
import com.shieldpay.fraud.graph.GraphMaintenance.Rated;
import com.shieldpay.fraud.graph.GraphPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** The nightly jobs: communities, reconciliation with the ledger, and removal of old edges. */
public final class GraphUpkeep {

    /** Port to the database of transaction-ingestion, through its read API. */
    public interface Ledger {
        Iterator<EnrichedTransaction> between(Instant from, Instant to);
    }

    /** Port to cold storage. Returns only when the batch is safe. */
    public interface Archive extends Consumer<List<Edge>> {}

    private final GraphMaintenance graph;
    private final CommunityRules rules;
    private final GraphPolicy policy;
    private final GraphObserver observer;
    private final Clock clock;

    public GraphUpkeep(GraphMaintenance graph, GraphPolicy policy, GraphObserver observer, Clock clock) {
        this.graph = graph;
        this.rules = new CommunityRules(policy);
        this.policy = policy;
        this.observer = observer;
        this.clock = clock;
    }

    /** Returns false when the graph had no clear groups and the old result was kept. */
    public boolean refreshCommunities() {
        GraphMaintenance.Communities found = graph.communities(clock.instant());
        Optional<List<Rated>> rated = rules.rate(found);
        rated.ifPresent(graph::store);
        observer.refreshed(found.modularity(), found.list().size(), (int) rated.stream().flatMap(List::stream).filter(r -> rules.suspicious(r.suspicion())).count());
        return rated.isPresent();
    }

    public long prune(Archive archive) {
        long edges = graph.prune(clock.instant().minus(Duration.ofDays(policy.retentionDays())), archive);
        observer.pruned(edges);
        return edges;
    }

    /** Compares one period of the ledger with the graph and adds what is missing. Returns the number of gaps. */
    public int reconcile(Ledger ledger, Instant from, Instant to) {
        int checked = 0;
        int incomplete = 0;
        List<EnrichedTransaction> batch = new ArrayList<>();
        for (Iterator<EnrichedTransaction> all = ledger.between(from, to); all.hasNext();) {
            batch.add(all.next());
            if (batch.size() == policy.updateBatch() || !all.hasNext()) {
                checked += batch.size();
                incomplete += graph.repair(batch);
                batch.clear();
            }
        }
        observer.repaired(checked, incomplete);
        return incomplete;
    }
}
