# ADR-024: Two alerts for the detection rate: a replay now, the truth later

Status: Accepted (Day 12)
Related: ADR-014, ADR-023, brief pp.10, 15, 33. Scenarios: [detection-probe.yaml](../../configs/monitoring/detection-probe.yaml)

## Context

The brief wants a page when the detection rate falls below 80% (P1, p.15). It also says that confirmed labels arrive 30 to 90 days later (p.33). An alert on the true rate therefore wakes somebody up for a problem that is a month old. And the case that really needs a page stays silent: a rule set, a model or an empty Redis that lets fraud pass **now**, while all services are healthy and fast.

## Decision

1. **A probe replays six known attacks and one honest payment every 5 minutes** through `ComputeScore` of risk-scoring, with invented cards. Fewer than 80% caught in two rounds: P1 `DetectionProbeFailed`, within 5 to 11 minutes.
2. **The true rate stays an alert too**: P1 `DetectionRateBelow80` on the newest week whose labels are at least 30 days old. Its runbook treats it as a new kind of fraud, not as a failure.
3. **The honest payment is the control.** Declining everything would catch every attack. If it is not approved, there is an alert of its own (P2).
4. **No answer is neither right nor wrong.** It counts in `DetectionProbeSilent` (P2).
   A **degraded** answer is asked again too (changed on Day 13): there the margin of a fallback decided, not the detection, and `FullSignalRatioLow` watches the missing engines. Found in the smoke test, where the honest payment became a step-up while a JVM started; the log line of the decision named the missing engines. After three attempts a degraded answer counts as it is.
5. **One attack may be missed.** With six attacks, 80% means that at most one is missed. It happened in a test: a feature was read after its deadline, and a rule could not decide. This is a known property of the platform (ADR-014), and not a reason for a page at night.
6. **The probe calls risk-scoring directly** and not the gateway. Nothing is stored, published or sent to analysts, and no statistics of clients change. What remains are counters in Redis that end by themselves. The mesh allows it this single method.

## Alternatives considered

- **Only the true rate.** Literal, and 30 days too late.
- **Share of declined payments as a replacement.** Cheap. It is also in use (`DecisionMixChanged`, P2), but a holiday changes it as well, so it must not page.
- **Replay through the gateway as a client.** Would test more. But it would create payments, cases and audit entries that are not real, and the audit chain cannot forget them.
- **Cases closed by analysts as labels.** Quick, but they cover only what was stopped. Missed fraud is not in them, and it is the question here.

## Consequences

- The probe proves only that **known** attacks are still caught. It says nothing about new ones and is not a detection rate. The dashboard shows both values next to each other, with their names.
- 17 payments per round are 0.2% of the average load (ESTIMATE). They are in the metrics of the decisions.
- The scenarios grow old. After a change of rules on purpose, a scenario may fail, and it has to be changed in the same review.
- An attacker inside the cluster who takes over the probe can ask for scores. They can use this to find the limits. The probe has no other right, and its calls are in the log of the mesh.
