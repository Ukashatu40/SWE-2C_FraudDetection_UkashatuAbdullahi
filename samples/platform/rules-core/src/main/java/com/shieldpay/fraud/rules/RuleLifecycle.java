package com.shieldpay.fraud.rules;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Lifecycle of one rule version (p.32). A version never changes: an edit or a rollback creates a new one.
 * Immutable, each step returns the next state.
 */
public record RuleLifecycle(State state, String author, String reviewer, String approver, Instant approvedAt, boolean emergency) {

    public enum State { DRAFT, REVIEW, APPROVED, ACTIVE, DEPRECATED, RETIRED }

    public enum Command { SUBMIT, REJECT, REVIEW, APPROVE, ACTIVATE, DEPRECATE, RETIRE }

    public enum Role { RULE_ANALYST, RULE_MANAGER, RISK_DIRECTOR, SYSTEM }

    public static final Duration SHADOW_PERIOD = Duration.ofDays(7);

    static final Map<Command, Role> ACTOR = Map.of(Command.SUBMIT, Role.RULE_ANALYST, Command.REJECT, Role.RULE_MANAGER, Command.REVIEW, Role.RULE_MANAGER,
            Command.APPROVE, Role.RISK_DIRECTOR, Command.ACTIVATE, Role.SYSTEM, Command.DEPRECATE, Role.RULE_MANAGER, Command.RETIRE, Role.SYSTEM);
    static final Map<Command, State> FROM = Map.of(Command.SUBMIT, State.DRAFT, Command.REJECT, State.REVIEW, Command.REVIEW, State.REVIEW,
            Command.APPROVE, State.REVIEW, Command.ACTIVATE, State.APPROVED, Command.DEPRECATE, State.ACTIVE, Command.RETIRE, State.DEPRECATED);
    static final Map<Command, State> TO = Map.of(Command.SUBMIT, State.REVIEW, Command.REJECT, State.DRAFT, Command.REVIEW, State.REVIEW,
            Command.APPROVE, State.APPROVED, Command.ACTIVATE, State.ACTIVE, Command.DEPRECATE, State.DEPRECATED, Command.RETIRE, State.RETIRED);

    public static RuleLifecycle draft(String author, boolean emergency) {
        return new RuleLifecycle(State.DRAFT, author, null, null, null, emergency);
    }

    public RuleLifecycle apply(Command command, String user, Role role, Instant now) {
        require(state == FROM.get(command), command + " is not allowed in state " + state);
        require(role == ACTOR.get(command), command + " needs the role " + ACTOR.get(command));
        State next = TO.get(command);
        return switch (command) {
            case SUBMIT -> {
                require(user.equals(author), "only the author submits a draft");
                yield new RuleLifecycle(next, author, null, null, null, emergency);
            }
            case REJECT -> new RuleLifecycle(next, author, null, null, null, emergency);
            case REVIEW -> {
                require(!user.equals(author), "the author cannot review the rule");
                yield new RuleLifecycle(next, author, user, null, null, emergency);
            }
            case APPROVE -> {
                require(reviewer != null, "the review has not passed");
                require(!Set.of(author, reviewer).contains(user), "the approver must be a third person");
                yield new RuleLifecycle(next, author, reviewer, user, now, emergency);
            }
            case ACTIVATE -> {
                require(emergency || !now.isBefore(approvedAt.plus(SHADOW_PERIOD)), "the shadow period of 7 days has not ended");
                yield new RuleLifecycle(next, author, reviewer, approver, approvedAt, emergency);
            }
            case DEPRECATE, RETIRE -> new RuleLifecycle(next, author, reviewer, approver, approvedAt, emergency);
        };
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
