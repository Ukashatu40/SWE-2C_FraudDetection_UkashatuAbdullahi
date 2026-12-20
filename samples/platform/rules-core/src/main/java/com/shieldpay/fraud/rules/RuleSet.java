package com.shieldpay.fraud.rules;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** An immutable, complete set of rules: the unit that is activated or not (p.17). */
public record RuleSet(String version, Instant activeFrom, List<Rule> active, List<Rule> shadow) {

    public RuleSet {
        active = active.stream().sorted(Rule.ORDER).toList();
        shadow = shadow.stream().sorted(Rule.ORDER).toList();
        Set<String> before = new HashSet<>();
        for (Rule r : active) {
            if (!before.containsAll(r.uses())) {
                throw new IllegalArgumentException(r.ref() + " uses a rule that is not active before it: " + r.uses());
            }
            before.add(r.id());
        }
    }

    /** Window features that the active rules read. The engine asks the feature store for exactly these. */
    public Set<String> features() {
        return active.stream().flatMap(r -> r.features().stream()).collect(Collectors.toUnmodifiableSet());
    }
}
