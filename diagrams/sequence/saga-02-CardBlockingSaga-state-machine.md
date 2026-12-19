# CardBlockingSaga: state machine

Generated from configs/events/sagas.yaml.

```mermaid
stateDiagram-v2
  [*] --> BLOCKING: case_resolved then StartCardBlockingSaga and RequestCardBlock when started by the parent saga for confirmed fraud
  BLOCKING --> REPLACING: card_blocked then RequestCardReplacement
  BLOCKING --> COMPENSATED: case_reopened then CompensateCardBlockingSaga when the block request is still in the outbox and has not reached the issuer
  BLOCKING --> ATTENTION_REQUIRED: card_block_failed then FlagCardBlockingSagaForAttention when retries exhausted
  REPLACING --> FINALISING: card_replacement_issued then RequestCaseNotice and CorrectCustomerProfile
  REPLACING --> ATTENTION_REQUIRED: card_replacement_failed then FlagCardBlockingSagaForAttention when retries exhausted
  FINALISING --> COMPLETED: customer_profile_corrected then FinishCardBlockingSaga
  FINALISING --> ATTENTION_REQUIRED: timeout then FlagCardBlockingSagaForAttention
  COMPLETED --> [*]
  COMPENSATED --> [*]
  ATTENTION_REQUIRED --> [*]
```
