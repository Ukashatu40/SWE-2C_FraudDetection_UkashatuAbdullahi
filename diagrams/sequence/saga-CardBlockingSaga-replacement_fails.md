# CardBlockingSaga: Replacement fails after the block succeeded

Generated from configs/events/sagas.yaml.

```mermaid
sequenceDiagram
  participant O as Saga orchestrator in case-management
  participant CardSystem as Issuer card management system
  participant Child as Card Blocking Saga
  participant Analyst as Fraud analyst
  Analyst-->>O: case_resolved
  Note over O: started by the parent saga for confirmed fraud
  O->>Child: StartCardBlockingSaga
  O->>CardSystem: RequestCardBlock
  Note over O: state BLOCKING
  CardSystem-->>O: card_blocked
  O->>CardSystem: RequestCardReplacement
  Note over O: state REPLACING
  CardSystem-->>O: card_replacement_failed
  Note over O: retries exhausted
  O->>O: FlagCardBlockingSagaForAttention
  Note over O: state ATTENTION_REQUIRED
```
