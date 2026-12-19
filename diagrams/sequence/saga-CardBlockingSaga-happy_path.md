# CardBlockingSaga: Block, replace, notify and update the profile

Generated from configs/events/sagas.yaml.

```mermaid
sequenceDiagram
  participant O as Saga orchestrator in case-management
  participant CardSystem as Issuer card management system
  participant Notification as notification service
  participant Profile as customer-profile service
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
  CardSystem-->>O: card_replacement_issued
  O->>Notification: RequestCaseNotice
  O->>Profile: CorrectCustomerProfile
  Note over O: state FINALISING
  Profile-->>O: customer_profile_corrected
  O->>O: FinishCardBlockingSaga
  Note over O: state COMPLETED
```
