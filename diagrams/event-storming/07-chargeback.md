# Event Storming: Chargebacks

Generated from configs/events/event-model.yaml. 3 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_Chargeback["Aggregate: Chargeback (case-management)"]
    C_InitiateChargeback["InitiateChargeback"]:::cmd
    C_RecordChargebackOutcome["RecordChargebackOutcome"]:::cmd
    E_chargeback_initiated(["chargeback_initiated<br/>fraud.cases.events"]):::evt
    E_chargeback_outcome_received(["chargeback_outcome_received<br/>fraud.cases.events"]):::evt
    E_chargeback_submission_failed(["chargeback_submission_failed"]):::evt
  end
  X_chargeback_systems{{"chargeback-systems"}}:::ext
  R_RM_CASE_TIMELINE[("RM-CASE-TIMELINE")]:::rm
  R_RM_RULE_EFFECTIVENESS[("RM-RULE-EFFECTIVENESS")]:::rm
  R_RM_MODEL_PERFORMANCE[("RM-MODEL-PERFORMANCE")]:::rm
  T_InitiateChargeback["saga: FraudInvestigationSaga"]:::act
  P_PO_GRAPH_LABEL_CB{"PO-GRAPH-LABEL-CB"}:::pol
  GC_ApplyFraudLabel["ApplyFraudLabel<br/>stage: detection"]:::ghost
  P_PO_RULE_LABELS{"PO-RULE-LABELS"}:::pol
  GC_RecordRuleOutcome["RecordRuleOutcome<br/>silent command"]:::ghost
  C_InitiateChargeback --> E_chargeback_initiated
  E_chargeback_initiated -.-> X_chargeback_systems
  E_chargeback_initiated --> R_RM_CASE_TIMELINE
  C_RecordChargebackOutcome --> E_chargeback_outcome_received
  E_chargeback_outcome_received -.-> X_chargeback_systems
  E_chargeback_outcome_received --> R_RM_RULE_EFFECTIVENESS
  E_chargeback_outcome_received --> R_RM_MODEL_PERFORMANCE
  C_RecordChargebackOutcome --> E_chargeback_submission_failed
  E_chargeback_submission_failed -.-> X_chargeback_systems
  E_chargeback_submission_failed --> R_RM_CASE_TIMELINE
  T_InitiateChargeback --> C_InitiateChargeback
  X_chargeback_systems --> C_RecordChargebackOutcome
  E_chargeback_outcome_received --> P_PO_GRAPH_LABEL_CB
  P_PO_GRAPH_LABEL_CB --> GC_ApplyFraudLabel
  E_chargeback_outcome_received --> P_PO_RULE_LABELS
  P_PO_RULE_LABELS --> GC_RecordRuleOutcome
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
