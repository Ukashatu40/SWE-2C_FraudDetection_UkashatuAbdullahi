package com.shieldpay.fraud.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Gives one card one name, although it can appear with its number, with many tokens and under two keys.
 *
 * <p>Every value of a payment is hashed with every key. If one of these hashes was seen before, the card keeps the name
 * it got then, and the others are linked to it. The name is the first hash itself, so a new card needs no shared
 * counter, and two pods that see it at the same time choose the same one.
 */
public final class CardIdentity {

    /** hashes: strongest first, the first one is the name of a new card. */
    public record Candidates(List<String> hashes) {}

    private final Keyring keys;

    public CardIdentity(Keyring keys) {
        this.keys = keys;
    }

    /** The account reference comes first: it is the only value that all tokens of a card share. */
    public Candidates candidates(CardNumber card, boolean isToken, Optional<String> accountReference) {
        List<String> hashes = new ArrayList<>();
        accountReference.ifPresent(r -> hashes.addAll(keys.hashes("par", r)));
        hashes.addAll(keys.hashes(isToken ? "token" : "pan", card.digits()));
        return new Candidates(List.copyOf(hashes));
    }

    /** known: the stored links of these candidates, hash to name. */
    public static String name(Candidates candidates, Map<String, String> known) {
        return candidates.hashes().stream().map(known::get).filter(java.util.Objects::nonNull).findFirst().orElse(candidates.hashes().getFirst());
    }

    /** True if the values of one payment already belong to two names. History is then split; it is counted, not repaired. */
    public static boolean split(Map<String, String> known) {
        return known.values().stream().distinct().count() > 1;
    }
}
