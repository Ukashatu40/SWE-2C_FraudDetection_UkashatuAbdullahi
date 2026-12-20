package com.shieldpay.fraud.graph;

/**
 * A node next to the card: something it uses or is registered with, or the card and its owner themselves (SELF).
 * The counts are other people at the same node. They are 0 for a public node, which is not followed.
 * {@code now}: this transaction uses it, or the customer registered it. Otherwise it is from the past of the card.
 */
public record Neighbour(String type, String ref, String relationship, boolean now, boolean isPublic, Label label, int others, int confirmedOthers, int compromisedOthers, int newOthers, String communityId,
                        double communitySuspicion, int centralityRank) {

    /** CONFIRMED belongs to a fraudster. COMPROMISED is the card of a victim, which is no reason to suspect its owner. */
    public enum Label { NONE, CONFIRMED, COMPROMISED }

    public static final String SELF = "SELF";

    boolean self() {
        return relationship.equals(SELF);
    }

    /** A label on a public place would accuse everybody who uses it. */
    boolean fraudulent() {
        return label == Label.CONFIRMED && !isPublic;
    }
}
