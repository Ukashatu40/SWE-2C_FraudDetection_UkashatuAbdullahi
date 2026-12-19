# FraudInvestigationSaga: Confirmed fraud with an automatic freeze

Generated from configs/events/sagas.yaml.

```mermaid
sequenceDiagram
  participant O as Saga orchestrator in case-management
  participant CardSystem as Issuer card management system
  participant Notification as notification service
  participant Chargeback as Chargeback systems
  participant Child as Card Blocking Saga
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
  Analyst-->>O: case_resolved
  Note over O: confirmed fraud
  O->>Child: StartCardBlockingSaga
  O->>Chargeback: InitiateChargeback
  Note over O: state CONFIRMED
  Child-->>O: card_blocking_saga_completed
  Chargeback-->>O: chargeback_initiated
  O->>O: FinishInvestigationSaga
  Note over O: state COMPLETED
```
