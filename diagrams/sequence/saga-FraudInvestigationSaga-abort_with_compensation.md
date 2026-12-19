# FraudInvestigationSaga: Supervisor aborts and compensations run

Generated from configs/events/sagas.yaml.

```mermaid
sequenceDiagram
  participant O as Saga orchestrator in case-management
  participant CardSystem as Issuer card management system
  participant Notification as notification service
  participant Analyst as Fraud analyst
  participant Risk as risk-scoring service
  Risk-->>O: fraud_alert_raised
  O->>O: StartInvestigationSaga
  O->>O: CreateCase
  Note over O: state STARTED
  Note over O: case_created
  Note over O: freeze policy met
  O->>CardSystem: RequestCardFreeze
  Note over O: state FREEZING
  CardSystem-->>O: card_frozen
  O->>Notification: RequestCaseNotice
  O->>O: AssignCase
  Note over O: state ASSIGNING
  Note over O: case_assigned
  Note over O: state AWAITING_RESOLUTION
  Analyst-->>O: investigation_aborted
  Note over O: the card was frozen
  O->>CardSystem: RequestCardUnfreeze
  Note over O: state ABORTING
  CardSystem-->>O: card_unfrozen
  O->>Notification: RequestCaseNotice
  O->>O: CancelCase
  Note over O: state ABORTING_CASE
  Note over O: case_cancelled
  O->>O: CompensateInvestigationSaga
  Note over O: state COMPENSATED
```
