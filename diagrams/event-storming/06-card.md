# Event Storming: Card actions

Generated from configs/events/event-model.yaml. 12 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_CardAction["Aggregate: CardAction (case-management)"]
    C_RequestCardFreeze["RequestCardFreeze"]:::cmd
    C_RecordCardActionResult["RecordCardActionResult"]:::cmd
    C_RequestCardUnfreeze["RequestCardUnfreeze"]:::cmd
    C_RequestCardBlock["RequestCardBlock"]:::cmd
    C_RequestCardReplacement["RequestCardReplacement"]:::cmd
    E_card_freeze_requested(["card_freeze_requested<br/>fraud.cases.events"]):::evt
    E_card_frozen(["card_frozen<br/>fraud.cases.events"]):::evt
    E_card_freeze_failed(["card_freeze_failed"]):::evt
    E_card_unfreeze_requested(["card_unfreeze_requested<br/>fraud.cases.events"]):::evt
    E_card_unfrozen(["card_unfrozen<br/>fraud.cases.events"]):::evt
    E_card_block_requested(["card_block_requested<br/>fraud.cases.events"]):::evt
    E_card_blocked(["card_blocked<br/>fraud.cases.events"]):::evt
    E_card_replacement_requested(["card_replacement_requested<br/>fraud.cases.events"]):::evt
    E_card_replacement_issued(["card_replacement_issued<br/>fraud.cases.events"]):::evt
    E_card_unfreeze_failed(["card_unfreeze_failed"]):::evt
    E_card_block_failed(["card_block_failed"]):::evt
    E_card_replacement_failed(["card_replacement_failed"]):::evt
  end
  X_issuer_card_system{{"issuer-card-system"}}:::ext
  R_RM_CASE_TIMELINE[("RM-CASE-TIMELINE")]:::rm
  T_RequestCardBlock["saga: CardBlockingSaga"]:::act
  T_RequestCardFreeze["saga: FraudInvestigationSaga"]:::act
  T_RequestCardReplacement["saga: CardBlockingSaga"]:::act
  T_RequestCardUnfreeze["saga: FraudInvestigationSaga"]:::act
  C_RequestCardFreeze --> E_card_freeze_requested
  E_card_freeze_requested -.-> X_issuer_card_system
  C_RecordCardActionResult --> E_card_frozen
  E_card_frozen -.-> X_issuer_card_system
  E_card_frozen --> R_RM_CASE_TIMELINE
  C_RecordCardActionResult --> E_card_freeze_failed
  E_card_freeze_failed -.-> X_issuer_card_system
  E_card_freeze_failed --> R_RM_CASE_TIMELINE
  C_RequestCardUnfreeze --> E_card_unfreeze_requested
  E_card_unfreeze_requested -.-> X_issuer_card_system
  C_RecordCardActionResult --> E_card_unfrozen
  E_card_unfrozen -.-> X_issuer_card_system
  E_card_unfrozen --> R_RM_CASE_TIMELINE
  C_RequestCardBlock --> E_card_block_requested
  E_card_block_requested -.-> X_issuer_card_system
  C_RecordCardActionResult --> E_card_blocked
  E_card_blocked -.-> X_issuer_card_system
  E_card_blocked --> R_RM_CASE_TIMELINE
  C_RequestCardReplacement --> E_card_replacement_requested
  E_card_replacement_requested -.-> X_issuer_card_system
  C_RecordCardActionResult --> E_card_replacement_issued
  E_card_replacement_issued -.-> X_issuer_card_system
  E_card_replacement_issued --> R_RM_CASE_TIMELINE
  C_RecordCardActionResult --> E_card_unfreeze_failed
  E_card_unfreeze_failed -.-> X_issuer_card_system
  E_card_unfreeze_failed --> R_RM_CASE_TIMELINE
  C_RecordCardActionResult --> E_card_block_failed
  E_card_block_failed -.-> X_issuer_card_system
  E_card_block_failed --> R_RM_CASE_TIMELINE
  C_RecordCardActionResult --> E_card_replacement_failed
  E_card_replacement_failed -.-> X_issuer_card_system
  E_card_replacement_failed --> R_RM_CASE_TIMELINE
  X_issuer_card_system --> C_RecordCardActionResult
  T_RequestCardBlock --> C_RequestCardBlock
  T_RequestCardFreeze --> C_RequestCardFreeze
  T_RequestCardReplacement --> C_RequestCardReplacement
  T_RequestCardUnfreeze --> C_RequestCardUnfreeze
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
