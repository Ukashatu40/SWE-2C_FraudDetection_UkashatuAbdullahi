# Event Storming: Saga lifecycle

Generated from configs/events/event-model.yaml. 6 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_FraudInvestigationSaga["Aggregate: FraudInvestigationSaga (case-management)"]
    C_StartInvestigationSaga["StartInvestigationSaga"]:::cmd
    C_FinishInvestigationSaga["FinishInvestigationSaga"]:::cmd
    C_CompensateInvestigationSaga["CompensateInvestigationSaga"]:::cmd
    E_investigation_saga_started(["investigation_saga_started"]):::evt
    E_investigation_saga_completed(["investigation_saga_completed"]):::evt
    E_investigation_saga_compensated(["investigation_saga_compensated"]):::evt
  end
  subgraph AG_CardBlockingSaga["Aggregate: CardBlockingSaga (case-management)"]
    C_StartCardBlockingSaga["StartCardBlockingSaga"]:::cmd
    C_FinishCardBlockingSaga["FinishCardBlockingSaga"]:::cmd
    C_CompensateCardBlockingSaga["CompensateCardBlockingSaga"]:::cmd
    E_card_blocking_saga_started(["card_blocking_saga_started"]):::evt
    E_card_blocking_saga_completed(["card_blocking_saga_completed"]):::evt
    E_card_blocking_saga_compensated(["card_blocking_saga_compensated"]):::evt
  end
  T_CompensateCardBlockingSaga["system: case-management"]:::act
  T_CompensateInvestigationSaga["system: case-management"]:::act
  T_FinishCardBlockingSaga["system: case-management"]:::act
  T_FinishInvestigationSaga["system: case-management"]:::act
  T_StartCardBlockingSaga["saga: FraudInvestigationSaga"]:::act
  P_PO_ALERT_TO_SAGA{"PO-ALERT-TO-SAGA"}:::pol
  G_fraud_alert_raised(["fraud_alert_raised<br/>stage: decision"]):::ghost
  C_StartInvestigationSaga --> E_investigation_saga_started
  C_FinishInvestigationSaga --> E_investigation_saga_completed
  C_CompensateInvestigationSaga --> E_investigation_saga_compensated
  C_StartCardBlockingSaga --> E_card_blocking_saga_started
  C_FinishCardBlockingSaga --> E_card_blocking_saga_completed
  C_CompensateCardBlockingSaga --> E_card_blocking_saga_compensated
  T_CompensateCardBlockingSaga --> C_CompensateCardBlockingSaga
  T_CompensateInvestigationSaga --> C_CompensateInvestigationSaga
  T_FinishCardBlockingSaga --> C_FinishCardBlockingSaga
  T_FinishInvestigationSaga --> C_FinishInvestigationSaga
  T_StartCardBlockingSaga --> C_StartCardBlockingSaga
  P_PO_ALERT_TO_SAGA --> C_StartInvestigationSaga
  G_fraud_alert_raised --> P_PO_ALERT_TO_SAGA
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
