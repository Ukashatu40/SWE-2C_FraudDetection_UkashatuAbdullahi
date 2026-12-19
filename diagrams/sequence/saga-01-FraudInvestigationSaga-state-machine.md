# FraudInvestigationSaga: state machine

Generated from configs/events/sagas.yaml.

```mermaid
stateDiagram-v2
  [*] --> STARTED: fraud_alert_raised then StartInvestigationSaga and CreateCase
  STARTED --> FREEZING: case_created then RequestCardFreeze when freeze policy met
  STARTED --> ASSIGNING: case_created then AssignCase when freeze policy not met
  FREEZING --> ASSIGNING: card_frozen then RequestCaseNotice and AssignCase
  FREEZING --> ASSIGNING: card_freeze_failed then FlagInvestigationSagaForAttention and AssignCase when retries exhausted
  ASSIGNING --> AWAITING_RESOLUTION: case_assigned
  ASSIGNING --> ASSIGNING: case_escalated
  AWAITING_RESOLUTION --> AWAITING_RESOLUTION: case_escalated
  AWAITING_RESOLUTION --> CONFIRMED: case_resolved then StartCardBlockingSaga and InitiateChargeback when confirmed fraud
  CONFIRMED --> COMPLETED: all of card_blocking_saga_completed and chargeback_initiated then FinishInvestigationSaga
  CONFIRMED --> ATTENTION_REQUIRED: chargeback_submission_failed then FlagInvestigationSagaForAttention when retries exhausted
  CONFIRMED --> ATTENTION_REQUIRED: card_blocking_saga_needs_attention then FlagInvestigationSagaForAttention
  AWAITING_RESOLUTION --> UNWINDING: case_resolved then RequestCardUnfreeze when false positive and the card was frozen
  AWAITING_RESOLUTION --> COMPENSATED: case_resolved then CompensateInvestigationSaga when false positive and the card was not frozen
  UNWINDING --> COMPENSATED: card_unfrozen then RequestCaseNotice and CompensateInvestigationSaga
  UNWINDING --> ATTENTION_REQUIRED: card_unfreeze_failed then FlagInvestigationSagaForAttention when retries exhausted
  STARTED --> ABORTING: investigation_aborted then RequestCardUnfreeze when the card was frozen
  FREEZING --> ABORTING: investigation_aborted then RequestCardUnfreeze when the card was frozen
  ASSIGNING --> ABORTING: investigation_aborted then RequestCardUnfreeze when the card was frozen
  AWAITING_RESOLUTION --> ABORTING: investigation_aborted then RequestCardUnfreeze when the card was frozen
  STARTED --> ABORTING_CASE: investigation_aborted then CancelCase when the card was not frozen
  FREEZING --> ABORTING_CASE: investigation_aborted then CancelCase when the card was not frozen
  ASSIGNING --> ABORTING_CASE: investigation_aborted then CancelCase when the card was not frozen
  AWAITING_RESOLUTION --> ABORTING_CASE: investigation_aborted then CancelCase when the card was not frozen
  ABORTING --> ABORTING_CASE: card_unfrozen then RequestCaseNotice and CancelCase
  ABORTING --> ATTENTION_REQUIRED: card_unfreeze_failed then FlagInvestigationSagaForAttention when retries exhausted
  ABORTING_CASE --> COMPENSATED: case_cancelled then CompensateInvestigationSaga
  COMPLETED --> [*]
  COMPENSATED --> [*]
  ATTENTION_REQUIRED --> [*]
```
