# ADR-007: Saga orchestration, compensation and pivot rules

Status: Accepted (Day 6)
Related: ADR-002 (decomposition), ADR-004 (critical path orchestration), configs/events/sagas.yaml

## Context

The brief requires three sagas with compensation logic (p.31). It says to use orchestration for the complex fraud workflows and choreography for simpler pipelines (p.7). It lists the Fraud Investigation steps in two different orders: freeze first on p.7, case creation first on p.31.

## Decision

1. Transaction Processing is a hybrid saga. The synchronous decision path is orchestrated by risk-scoring (ADR-004). The asynchronous tail (graph, features, alert, notices, profile) is choreographed by policies. No step has a compensation: nothing outside the platform changes before the decision is returned, so failures degrade the decision or fail closed.
2. Fraud Investigation and Card Blocking are orchestrated by case-management. State is stored in PostgreSQL next to the cases. Commands go through an outbox with ids of the form saga_id:step_id, so retries are idempotent. A row lock allows one orchestrator per saga. Replies are matched on saga_id and saga_step.
3. Every step has a kind: compensatable, pivot, retriable or wait. Compensations run in reverse step order. A compensation that depends on another being confirmed waits for it: the correction notice is sent only after card_unfrozen.
4. The case is created before the card is frozen. Creation is a local transaction, and the freeze becomes the first step with an external side effect.
5. The freeze is conditional. ASSUMED default: score 800 or more, or a rule that requests a block. Manual-review cases keep the card active.
6. A failed freeze does not stop the investigation. It raises an attention alert. A failed unfreeze after a false positive is P1 because the customer is locked out.
7. Notices are fire and forget. The saga waits only for the request to be published.
8. Blocking the card is the pivot of the Card Blocking Saga. After it, only forward recovery is allowed. A chargeback is not compensated by the saga. Reversal after a reopened case is a manual process.

## Alternatives considered

- Choreography for the investigation: the logic would spread over four services and the compensation order would be implicit. Rejected.
- A saga with compensation for the decision path: there is nothing to compensate, and it adds latency. Rejected.
- Freeze before case creation (p.7 order): a failed case write would leave a frozen card with no case. Rejected.
- A workflow engine (Temporal or Camunda): the state machines are small (11 and 6 states), and a new runtime adds operating cost. To be revisited if more sagas appear.

## Consequences

- case-management runs and scales an orchestrator and owns the saga tables.
- ATTENTION_REQUIRED needs an operations runbook and alert routing: done on Day 12 (alerts SagaCustomerAtRisk and SagaNeedsAttention with their runbooks).
- Open: one case per card at a time (duplicate alerts), reopening a case after saga completion, the 800 threshold.
