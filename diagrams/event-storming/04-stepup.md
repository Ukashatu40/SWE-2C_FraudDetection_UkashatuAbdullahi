# Event Storming: Step-up authentication

Generated from configs/events/event-model.yaml. 4 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_StepUpChallenge["Aggregate: StepUpChallenge (risk-scoring)"]
    C_RequestStepUp["RequestStepUp"]:::cmd
    C_RecordStepUpResult["RecordStepUpResult"]:::cmd
    C_ExpireStepUp["ExpireStepUp"]:::cmd
    E_step_up_requested(["step_up_requested"]):::evt
    E_step_up_succeeded(["step_up_succeeded"]):::evt
    E_step_up_failed(["step_up_failed"]):::evt
    E_step_up_timed_out(["step_up_timed_out"]):::evt
  end
  X_mobile_app{{"mobile-app"}}:::ext
  T_ExpireStepUp["schedule: per challenge"]:::act
  P_PO_STEPUP{"PO-STEPUP"}:::pol
  G_risk_decision_made(["risk_decision_made<br/>stage: decision"]):::ghost
  P_PO_STEPUP_FAIL_NOTICE{"PO-STEPUP-FAIL-NOTICE"}:::pol
  GC_RequestDecisionNotice["RequestDecisionNotice<br/>stage: decision"]:::ghost
  C_RequestStepUp --> E_step_up_requested
  E_step_up_requested -.-> X_mobile_app
  C_RecordStepUpResult --> E_step_up_succeeded
  E_step_up_succeeded -.-> X_mobile_app
  C_RecordStepUpResult --> E_step_up_failed
  E_step_up_failed -.-> X_mobile_app
  C_ExpireStepUp --> E_step_up_timed_out
  T_ExpireStepUp --> C_ExpireStepUp
  X_mobile_app --> C_RecordStepUpResult
  P_PO_STEPUP --> C_RequestStepUp
  G_risk_decision_made --> P_PO_STEPUP
  E_step_up_failed --> P_PO_STEPUP_FAIL_NOTICE
  P_PO_STEPUP_FAIL_NOTICE --> GC_RequestDecisionNotice
  E_step_up_timed_out --> P_PO_STEPUP_FAIL_NOTICE
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
