package com.shieldpay.fraud.probe.application;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.probe.application.ProbeObserver.Result;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** One round: replay every scenario and compare the decision with what is known. */
public final class RunProbe {

    /**
     * A single lost call says nothing about detection, nor does a degraded answer: there a fallback margin decided, and the
     * full-signal alert watches that. Both are asked again; repeating is safe, because the id of the payment stays the same.
     * After the last attempt a degraded answer counts as it is.
     */
    private static final int ATTEMPTS = 3;

    private final List<Scenario> scenarios;
    private final Decisions decisions;
    private final ProbeObserver observer;
    private final Clock clock;

    public RunProbe(List<Scenario> scenarios, Decisions decisions, ProbeObserver observer, Clock clock) {
        if (scenarios.stream().noneMatch(Scenario::fraud) || scenarios.stream().allMatch(Scenario::fraud)) {
            throw new IllegalArgumentException("the probe needs attacks and at least one honest payment");
        }
        this.scenarios = List.copyOf(scenarios);
        this.decisions = decisions;
        this.observer = observer;
        this.clock = clock;
    }

    public void run() {
        String round = UUID.randomUUID().toString();
        for (Scenario s : scenarios) {
            observer.checked(s, check(s, round));
        }
        observer.roundFinished();
    }

    private Result check(Scenario scenario, String round) {
        Optional<Decisions.Answer> last = Optional.empty();
        for (var payment : scenario.payments(round, clock.instant())) {
            last = Optional.empty();
            for (int i = 0; i < ATTEMPTS && (last.isEmpty() || last.get().degraded()); i++) {
                Optional<Decisions.Answer> answer = decisions.decide(scenario.id(), payment);
                if (answer.isPresent()) { // a lost call does not replace a degraded answer
                    last = answer;
                }
            }
            if (last.isEmpty()) {
                return Result.UNANSWERED; // the payments after it would meet other counters than intended
            }
        }
        boolean stopped = last.orElseThrow().action() != DecisionAction.DECISION_ACTION_AUTO_APPROVE;
        return stopped == scenario.fraud() ? Result.CORRECT : Result.WRONG;
    }
}
