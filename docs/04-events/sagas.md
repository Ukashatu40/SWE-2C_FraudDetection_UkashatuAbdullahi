# Sagas (generated)

Generated from configs/events/sagas.yaml by samples/event-model/generate_saga_docs.py. Do not edit by hand.

## Common design

- **style rule**: Orchestration for the complex fraud workflows, choreography for the simple pipeline [PDF p.7]. The orchestrator lives in case-management (ADR-002 BD6).
- **state storage**: PostgreSQL tables saga_instance (saga_id, type, case_id, state, version, deadline_at) and saga_step_log (saga_id, step_id, attempt, command_id, result, at), in the same database as the cases.
- **command delivery**: Every command is written to the outbox in the same local transaction as the state change, then published or called. Command ids are saga_id:step_id so a retry is the same command.
- **reply correlation**: Replies carry saga_id and saga_step (CaseEvent fields 11 and 12). The orchestrator ignores replies that do not match the current step (duplicates and late replies).
- **concurrency**: One orchestrator advances a saga at a time: a row lock (SELECT FOR UPDATE SKIP LOCKED) on saga_instance, plus an optimistic version check on every update.
- **recovery**: After a crash the orchestrator reloads non-terminal sagas, finds the current step in saga_step_log and re-issues its command. Idempotent commands make this safe.
- **timeouts and retries**: Each external step has a timeout and a bounded retry with exponential backoff and full jitter. Exhausted retries move the saga to ATTENTION_REQUIRED and raise an operations alert.
- **attention severity**: P1 when a customer is locked out or a confirmed-fraud card is still active, otherwise P2 [PDF p.15 alert levels].
- **observability**: Metrics saga_in_state{saga,state}, saga_step_duration_seconds, saga_compensations_total, saga_attention_total. trace_id is carried on every command and reply.

## TransactionProcessingSaga

Style: hybrid.

A synchronous decision path orchestrated by risk-scoring (ADR-004), followed by a choreographed asynchronous tail driven by policies.

Compensation: No distributed transaction exists: nothing outside the platform changes before the decision is returned. Failures degrade the decision or fail closed. The asynchronous tail is idempotent (consumers dedupe by event_id) and uses dead-letter queues.

### Steps

| Step | Name | Mode | Command or policy | RPC | Deadline (ms) | Success events | On failure | Compensation |
|---|---|---|---|---|---:|---|---|---|
| TP1 | Submit and validate | sync | SubmitTransaction | SubmitTransaction | 150 | transaction_received | invalid input is returned to the client with INVALID_ARGUMENT | none: nothing to undo before a decision exists |
| TP2 | Enrich with profile, geolocation and device risk | sync | EnrichTransaction | GetProfile | 15 | transaction_enriched | default profile or no device signal, flagged on the decision | none: read-only lookups |
| TP3 | Evaluate rules | sync | EvaluateRules | Evaluate | 30 | rule_evaluated | skip rules, apply conservative thresholds | none: evaluation has no side effects |
| TP4 | Score with ML | sync | ScoreTransaction | Score | 25 | ml_scored | rules-only scoring with a stricter approval threshold | none: scoring has no side effects |
| TP5 | Analyse relationships | sync | AnalyseRelationships | AnalyseRelationships | 35 | graph_signals_computed | proceed without graph signals and add a score margin | none: lookup only; graph updates happen later and asynchronously |
| TP6 | Aggregate and decide | sync | ComputeScore | ComputeScore | 66 | risk_decision_made | UNAVAILABLE to the caller, fail closed | none: the decision record is written once and is idempotent by transaction_id |
| TP7 | Return the decision | sync | ReturnDecision |  |  | transaction_decision_returned | a lost response is recovered by the client repeating channelReference | none: idempotent replay returns the stored decision |
| TP8 | Update the graph | async | PO-GRAPH-UPDATE |  |  |  |  | none: idempotent upsert; failures go to the DLQ and the daily reconciliation repairs the graph |
| TP9 | Update real-time features | async | PO-FEATURES |  |  |  |  | none: idempotent per transaction_id |
| TP10 | Raise a fraud alert | async | PO-ALERT-RAISE |  |  |  |  | none: alert starts the Fraud Investigation Saga, which owns its own compensation |
| TP11 | Notify the cardholder of a decline | async | PO-DECLINE-NOTICE |  |  |  |  | none: a notice is deduplicated by notification_id |
| TP12 | Request step-up authentication | async | PO-STEPUP |  |  |  |  | none: an unanswered challenge expires and ends in a decline notice |
| TP13 | Update the customer profile | async | PO-PROFILE-DECISION |  |  |  |  | none: incremental and versioned |

### Scenarios

- Normal decision: diagrams/sequence/saga-TransactionProcessingSaga-normal.md
- Graph analysis misses its deadline: diagrams/sequence/saga-TransactionProcessingSaga-graph_timeout.md

### Failure modes

| Scenario | Detection | Handling | Result |
|---|---|---|---|
| Rule engine unavailable | gRPC UNAVAILABLE or deadline of 30 ms | skip rules, conservative thresholds, decision marked degraded | decision still returned inside the budget |
| ML service unavailable | gRPC UNAVAILABLE or deadline of 25 ms | rules-only scoring with a stricter approval threshold | decision returned, detection accuracy reduced |
| Graph unavailable | gRPC UNAVAILABLE or deadline of 35 ms | proceed without graph, add a configurable score margin | decision returned, ring detection reduced |
| Persistence unavailable | database error within its 20 ms deadline | fail closed with UNAVAILABLE, no decision without a record | client retries with the same channelReference |
| Kafka unavailable | outbox relay errors, outbox age alert | decisions continue, events wait in the outbox | asynchronous steps are delayed, not lost |
| Duplicate submission | channelReference already stored | return the stored decision with idempotentReplay true | no second decision and no second alert |

## FraudInvestigationSaga

Style: orchestrated.

Ordering note: The brief lists the steps in two orders (p.7: freeze, then case; p.31: case, then freeze). This design creates the case first: it is a local transaction that cannot fail on a remote system, it gives the freeze something to attach to, and the freeze is then the first step with an external side effect.

Freeze policy: ASSUMED default: freeze the card automatically only when the decision is in the auto-decline band (score 800 or more) or a triggered rule requests a block. Manual-review cases keep the card active. Configurable by market and card product.

### Steps

| Step | Name | Command | Kind | Emits | Success | Failure | Retry and timeout | If it fails |
|---|---|---|---|---|---|---|---|---|
| I1 | Create the case | CreateCase | compensatable |  | case_created |  |  | local transaction: retried, then dead-lettered with a P2 alert |
| I2 | Freeze the card | RequestCardFreeze | compensatable | card_freeze_requested | card_frozen | card_freeze_failed | 3 attempts x 10 s, worst case 31.5 s | continue without the freeze and flag the saga for attention; the investigation must not stop because the issuer system failed |
| I3 | Notify the cardholder of the freeze | RequestCaseNotice | compensatable |  | case_notice_requested |  |  | fire and forget: the saga waits only for the request to be published; delivery failures are handled by notification and shown on the case timeline |
| I4 | Assign the case | AssignCase | retriable |  | case_assigned |  |  | queued until an analyst is available; the 4 hour SLA escalates through case_escalated [PDF p.12] |
| I5 | Investigate and decide | ResolveCase | wait |  | case_resolved |  |  | no timeout failure: escalation only |
| I6 | Block the card (child saga) | StartCardBlockingSaga | retriable |  | card_blocking_saga_completed | card_blocking_saga_needs_attention |  | the child saga owns recovery; the parent flags attention |
| I7 | Initiate the chargeback | InitiateChargeback | retriable |  | chargeback_initiated | chargeback_submission_failed | 3 attempts x 30 s, worst case 93.0 s | retried, then flagged for attention |

### Compensation matrix

| Step | Compensation command | Events | Issued by transitions | Note |
|---|---|---|---|---|
| I1 Create the case | CancelCase | case_cancelled | IT16B, IT17 |  |
| I2 Freeze the card | RequestCardUnfreeze | card_unfreeze_requested, card_unfrozen, card_unfreeze_failed | IT12, IT16 |  |
| I3 Notify the cardholder of the freeze | RequestCaseNotice | case_notice_requested | IT03, IT14, IT17 | correction notice, sent only after the unfreeze is confirmed after card_unfrozen |
| I4 Assign the case | none | | | assignment is internal and harmless; a reopened case is reassigned |
| I5 Investigate and decide | none | | | a human decision is not undone by the saga |
| I6 Block the card (child saga) | none | | | the child saga has a pivot step that cannot be undone |
| I7 Initiate the chargeback | none | | | a chargeback follows confirmed fraud and is not undone by the saga; reversal after a reopened case is a manual process designed with the case service |

### State machine

| Transition | From | Event | When | Commands | To | Note |
|---|---|---|---|---|---|---|
| IT00 | START | fraud_alert_raised |  | StartInvestigationSaga, CreateCase | STARTED |  |
| IT01 | STARTED | case_created | freeze policy met | RequestCardFreeze | FREEZING |  |
| IT02 | STARTED | case_created | freeze policy not met | AssignCase | ASSIGNING |  |
| IT03 | FREEZING | card_frozen |  | RequestCaseNotice, AssignCase | ASSIGNING |  |
| IT04 | FREEZING | card_freeze_failed | retries exhausted | FlagInvestigationSagaForAttention, AssignCase | ASSIGNING | continue without the freeze |
| IT05 | ASSIGNING | case_assigned |  |  | AWAITING_RESOLUTION |  |
| IT06 | ASSIGNING | case_escalated |  |  | ASSIGNING | SLA breach escalation |
| IT07 | AWAITING_RESOLUTION | case_escalated |  |  | AWAITING_RESOLUTION | SLA breach escalation |
| IT08 | AWAITING_RESOLUTION | case_resolved | confirmed fraud | StartCardBlockingSaga, InitiateChargeback | CONFIRMED |  |
| IT09 | CONFIRMED | all of card_blocking_saga_completed, chargeback_initiated |  | FinishInvestigationSaga | COMPLETED |  |
| IT10 | CONFIRMED | chargeback_submission_failed | retries exhausted | FlagInvestigationSagaForAttention | ATTENTION_REQUIRED |  |
| IT11 | CONFIRMED | card_blocking_saga_needs_attention |  | FlagInvestigationSagaForAttention | ATTENTION_REQUIRED |  |
| IT12 | AWAITING_RESOLUTION | case_resolved | false positive and the card was frozen | RequestCardUnfreeze | UNWINDING |  |
| IT13 | AWAITING_RESOLUTION | case_resolved | false positive and the card was not frozen | CompensateInvestigationSaga | COMPENSATED |  |
| IT14 | UNWINDING | card_unfrozen |  | RequestCaseNotice, CompensateInvestigationSaga | COMPENSATED |  |
| IT15 | UNWINDING | card_unfreeze_failed | retries exhausted | FlagInvestigationSagaForAttention | ATTENTION_REQUIRED | customer is locked out: P1 |
| IT16 | STARTED, FREEZING, ASSIGNING, AWAITING_RESOLUTION | investigation_aborted | the card was frozen | RequestCardUnfreeze | ABORTING |  |
| IT16B | STARTED, FREEZING, ASSIGNING, AWAITING_RESOLUTION | investigation_aborted | the card was not frozen | CancelCase | ABORTING_CASE |  |
| IT17 | ABORTING | card_unfrozen |  | RequestCaseNotice, CancelCase | ABORTING_CASE |  |
| IT18 | ABORTING | card_unfreeze_failed | retries exhausted | FlagInvestigationSagaForAttention | ATTENTION_REQUIRED | customer is locked out: P1 |
| IT19 | ABORTING_CASE | case_cancelled |  | CompensateInvestigationSaga | COMPENSATED |  |

Diagram: diagrams/sequence/saga-01-FraudInvestigationSaga-state-machine.md

### Scenarios

- Confirmed fraud with an automatic freeze (IT00 > IT01 > IT03 > IT05 > IT08 > IT09): diagrams/sequence/saga-FraudInvestigationSaga-confirmed_fraud.md
- False positive after an SLA escalation (IT00 > IT01 > IT03 > IT05 > IT07 > IT12 > IT14): diagrams/sequence/saga-FraudInvestigationSaga-false_positive_unwind.md
- Freeze fails and the investigation continues (IT00 > IT01 > IT04 > IT05 > IT08 > IT09): diagrams/sequence/saga-FraudInvestigationSaga-freeze_fails.md
- Supervisor aborts and compensations run (IT00 > IT01 > IT03 > IT05 > IT16 > IT17 > IT19): diagrams/sequence/saga-FraudInvestigationSaga-abort_with_compensation.md
- Unfreeze fails and a customer is locked out (IT00 > IT01 > IT03 > IT05 > IT12 > IT15): diagrams/sequence/saga-FraudInvestigationSaga-unfreeze_fails.md

### Failure modes

| Scenario | Detection | Handling | Result |
|---|---|---|---|
| Issuer system unavailable during the freeze | timeout of 10 s after 3 attempts | continue without the freeze, flag attention (P1 if the card is still active and fraud is likely) | case proceeds, exposure alert raised |
| Unfreeze fails after a false positive | card_unfreeze_failed after retries | flag attention at P1: the customer is locked out | manual unfreeze by operations |
| Orchestrator crashes mid-step | saga stuck in a non-terminal state past its deadline | recovery reloads the saga and re-issues the current command, idempotent by command id | no duplicate side effect |
| Duplicate or late reply | reply does not match the current step or saga_id | ignore and log | state unchanged |
| Chargeback system rejects the submission | chargeback_submission_failed | retry with backoff, then flag attention | manual filing |
| Alert arrives for a card that already has an open case | open case for the same card | attach the alert to the existing case and do not start a second saga (to be specified in the case service design) | one case per card at a time |

## CardBlockingSaga

Style: orchestrated.

### Steps

| Step | Name | Command | Kind | Emits | Success | Failure | Retry and timeout | If it fails |
|---|---|---|---|---|---|---|---|---|
| B1 | Block the card | RequestCardBlock | pivot | card_block_requested | card_blocked | card_block_failed | 3 attempts x 10 s, worst case 31.5 s | retried, then flag attention at P1 when the card is still active |
| B2 | Issue a replacement card | RequestCardReplacement | retriable | card_replacement_requested | card_replacement_issued | card_replacement_failed | 5 attempts x 30 s, worst case 165.0 s | forward recovery only: retried, then a manual task; the card stays blocked |
| B3 | Notify the cardholder | RequestCaseNotice | retriable |  | case_notice_requested |  |  | fire and forget; delivery failures handled by notification |
| B4 | Update the customer profile | CorrectCustomerProfile | retriable |  | customer_profile_corrected |  |  | retried by the RPC policy, then the step times out into attention |

### Compensation matrix

| Step | Compensation command | Events | Issued by transitions | Note |
|---|---|---|---|---|
| B1 Block the card | none | | | pivot: a block for confirmed fraud is not undone by the saga; reversing it is a manual, authorised action |
| B2 Issue a replacement card | none | | | after the pivot only forward recovery is allowed |
| B3 Notify the cardholder | none | | | a notice cannot be unsent |
| B4 Update the customer profile | none | | | after the pivot only forward recovery is allowed |

### State machine

| Transition | From | Event | When | Commands | To | Note |
|---|---|---|---|---|---|---|
| CB00 | START | case_resolved | started by the parent saga for confirmed fraud | StartCardBlockingSaga, RequestCardBlock | BLOCKING |  |
| CB01 | BLOCKING | card_blocked |  | RequestCardReplacement | REPLACING | pivot passed |
| CB02 | BLOCKING | case_reopened | the block request is still in the outbox and has not reached the issuer | CompensateCardBlockingSaga | COMPENSATED |  |
| CB03 | BLOCKING | card_block_failed | retries exhausted | FlagCardBlockingSagaForAttention | ATTENTION_REQUIRED | P1 when the card is still active |
| CB04 | REPLACING | card_replacement_issued |  | RequestCaseNotice, CorrectCustomerProfile | FINALISING |  |
| CB05 | REPLACING | card_replacement_failed | retries exhausted | FlagCardBlockingSagaForAttention | ATTENTION_REQUIRED |  |
| CB06 | FINALISING | customer_profile_corrected |  | FinishCardBlockingSaga | COMPLETED |  |
| CB07 | FINALISING | timeout |  | FlagCardBlockingSagaForAttention | ATTENTION_REQUIRED |  |

Diagram: diagrams/sequence/saga-02-CardBlockingSaga-state-machine.md

### Scenarios

- Block, replace, notify and update the profile (CB00 > CB01 > CB04 > CB06): diagrams/sequence/saga-CardBlockingSaga-happy_path.md
- Block fails after retries (CB00 > CB03): diagrams/sequence/saga-CardBlockingSaga-block_fails.md
- Case reopened before the request reaches the issuer (CB00 > CB02): diagrams/sequence/saga-CardBlockingSaga-interrupted_before_pivot.md
- Replacement fails after the block succeeded (CB00 > CB01 > CB05): diagrams/sequence/saga-CardBlockingSaga-replacement_fails.md

### Failure modes

| Scenario | Detection | Handling | Result |
|---|---|---|---|
| Block rejected or timed out | card_block_failed after 3 attempts | flag attention, P1 when the card is still active | operations block the card manually |
| Replacement fails after the block | card_replacement_failed after 5 attempts | no unblock, flag attention | manual replacement, customer informed |
| Fraud overturned after the block succeeded | case_reopened after card_blocked | no automatic reversal: the pivot is passed | manual, authorised unblock and reissue decision |
