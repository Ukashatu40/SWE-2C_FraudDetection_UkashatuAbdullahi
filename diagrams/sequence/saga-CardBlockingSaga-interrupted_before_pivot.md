# CardBlockingSaga: Case reopened before the request reaches the issuer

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
  Analyst-->>O: case_reopened
  Note over O: the block request is still in the outbox and has not reached the issuer
  O->>O: CompensateCardBlockingSaga
  Note over O: state COMPENSATED
```
