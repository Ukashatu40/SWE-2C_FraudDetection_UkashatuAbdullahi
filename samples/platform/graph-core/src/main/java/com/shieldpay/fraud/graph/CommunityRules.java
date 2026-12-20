package com.shieldpay.fraud.graph;

import com.shieldpay.fraud.graph.GraphMaintenance.Communities;
import com.shieldpay.fraud.graph.GraphMaintenance.Community;
import com.shieldpay.fraud.graph.GraphMaintenance.Rated;
import java.util.List;
import java.util.Optional;

/**
 * Decides which communities are suspicious (p.11). Modularity describes the whole division of the graph, not one
 * community, so it only decides whether the result is used at all. Each community is judged by itself.
 */
public final class CommunityRules {

    private final GraphPolicy.Communities policy;

    public CommunityRules(GraphPolicy policy) {
        this.policy = policy.communities();
    }

    /** Empty when the graph has no clear groups. Yesterday's result then stays. */
    public Optional<List<Rated>> rate(Communities found) {
        if (found.modularity() < policy.modularityAtLeast()) {
            return Optional.empty();
        }
        return Optional.of(found.list().stream().map(c -> new Rated(c, suspicion(c))).filter(r -> r.suspicion() > 0).toList());
    }

    /** 0 to 1: the share of confirmed fraudsters, or a fixed value for a group in which nearly all accounts are new. */
    public double suspicion(Community c) {
        if (c.customers() < policy.customersAtLeast() || c.conductance() > policy.conductanceAtMost()) {
            return 0;
        }
        double confirmed = (double) c.confirmedCustomers() / c.customers();
        boolean young = c.accounts() > 0 && c.youngAccounts() >= policy.youngShare() * c.accounts();
        return Math.max(confirmed, young ? policy.youngSuspicion() : 0);
    }

    public boolean suspicious(double suspicion) {
        return suspicion >= policy.suspiciousFrom();
    }
}
