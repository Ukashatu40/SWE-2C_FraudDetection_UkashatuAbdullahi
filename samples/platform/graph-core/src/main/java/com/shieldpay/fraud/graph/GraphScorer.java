package com.shieldpay.fraud.graph;

import com.shieldpay.fraud.events.v1.SuspiciousRelationship;
import com.shieldpay.fraud.events.v1.TopologyMatch;
import com.shieldpay.fraud.graph.GraphReader.Match;
import com.shieldpay.fraud.graph.GraphPolicy.Strengths;
import com.shieldpay.fraud.graph.GraphPolicy.Template;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;

/** Turns facts from the graph into a score from 0 to 1000 and its reasons. Thread-safe. */
public final class GraphScorer {

    /**
     * {@code usedByFraudsterBefore}: the card should be replaced. It is no part of the score.
     * {@code centralityRank} is 0 when nothing near the card is among the most central nodes.
     */
    public record Findings(int score, boolean usedByFraudsterBefore, OptionalInt hopsToFraud, String communityId, double communitySuspicion, int centralityRank, int newConnections, List<TopologyMatch> matches, List<SuspiciousRelationship> relationships) {}

    private final GraphPolicy policy;

    public GraphScorer(GraphPolicy policy) {
        this.policy = policy;
    }

    public Findings score(List<Neighbour> all, List<Match> matches) {
        // A thief who used this card has left links to his own device and address. They say that the card is compromised,
        // not that its owner is a fraudster.
        List<Neighbour> neighbours = all.stream().filter(Neighbour::now).toList();
        boolean usedBefore = all.stream().anyMatch(n -> !n.now() && n.fraudulent());
        Strengths s = policy.strengths();
        OptionalInt hops = neighbours.stream().mapToInt(GraphScorer::hops).filter(h -> h >= 0).min();
        int growth = neighbours.stream().mapToInt(Neighbour::newOthers).max().orElse(0);
        Neighbour community = neighbours.stream().filter(n -> !n.isPublic() && !n.communityId().isEmpty()).max(Comparator.comparingDouble(Neighbour::communitySuspicion)).orElse(null);
        double suspicion = community == null ? 0 : community.communitySuspicion();

        double innocent = 1;
        if (hops.isPresent()) {
            innocent *= 1 - s.hops().get(hops.getAsInt());
        }
        if (growth > policy.lookup().growthMoreThan()) {
            innocent *= 1 - s.growth();
        }
        innocent *= 1 - s.community() * suspicion;
        List<TopologyMatch> found = new ArrayList<>();
        for (Match m : matches) {
            Template t = policy.template(m.templateId());
            innocent *= 1 - t.strength();
            found.add(TopologyMatch.newBuilder().setTemplateId(t.id()).setTemplateName(t.name()).setMatchConfidence(t.strength()).build());
        }
        int rank = neighbours.stream().mapToInt(Neighbour::centralityRank).filter(r -> r > 0).min().orElse(0);
        return new Findings((int) Math.round(1000 * (1 - innocent)), usedBefore, hops, community == null ? "" : community.communityId(), suspicion, rank, growth, found, relationships(neighbours));
    }

    private static int hops(Neighbour n) {
        return n.fraudulent() ? n.self() ? 0 : 1 : n.confirmedOthers() > 0 ? 2 : -1;
    }

    /** What an analyst should look at: ties to a fraudster, and places where victims met. */
    private List<SuspiciousRelationship> relationships(List<Neighbour> neighbours) {
        return neighbours.stream().filter(n -> !n.self() && (hops(n) > 0 || n.compromisedOthers() >= policy.strengths().victimsShownFrom())).sorted(Comparator.comparingInt(GraphScorer::hops).thenComparing(Neighbour::ref)).limit(5)
                .map(n -> SuspiciousRelationship.newBuilder().setFromType("Card").setRelationship(n.relationship()).setToType(n.type()).setToRefHash(n.ref()).build()).toList();
    }
}
