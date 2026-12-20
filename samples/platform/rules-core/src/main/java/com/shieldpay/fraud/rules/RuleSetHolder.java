package com.shieldpay.fraud.rules;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Holds the rule set in use and the next one. The switch depends on the receive time of the transaction and not on
 * the clock of the pod, so every pod uses the same rules for the same transaction, with no mixed sets.
 */
public final class RuleSetHolder {

    private record State(RuleSet current, RuleSet next) {}

    private final AtomicReference<State> state;

    public RuleSetHolder(RuleSet initial) {
        this.state = new AtomicReference<>(new State(initial, null));
    }

    public RuleSet at(Instant receivedAt) {
        State s = state.get();
        return s.next != null && !receivedAt.isBefore(s.next.activeFrom()) ? s.next : s.current;
    }

    /** Announces the next rule set. A set that was already announced becomes current first if its time has come. */
    public void schedule(RuleSet next, Instant now) {
        state.updateAndGet(s -> new State(s.next != null && !now.isBefore(s.next.activeFrom()) ? s.next : s.current, next));
    }
}
