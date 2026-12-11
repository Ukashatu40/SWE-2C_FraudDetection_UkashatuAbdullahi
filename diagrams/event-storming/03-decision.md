# Event Storming: Risk decision

Generated from configs/events/event-model.yaml. 6 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_RiskDecision["Aggregate: RiskDecision (risk-scoring)"]
    C_ComputeScore["ComputeScore"]:::cmd
    C_RaiseFraudAlert["RaiseFraudAlert"]:::cmd
    C_RequestDecisionNotice["RequestDecisionNotice"]:::cmd
    C_ExplainDecision["ExplainDecision"]:::cmd
    E_risk_decision_made(["risk_decision_made<br/>fraud.decisions"]):::evt
    E_decision_degraded(["decision_degraded"]):::evt
    E_fraud_alert_raised(["fraud_alert_raised<br/>fraud.alerts"]):::evt
    E_decision_notice_requested(["decision_notice_requested<br/>fraud.notifications"]):::evt
    E_risk_explanation_accessed(["risk_explanation_accessed"]):::evt
  end
  subgraph AG_ThresholdProfile["Aggregate: ThresholdProfile (risk-scoring)"]
    C_ChangeThresholdProfile["ChangeThresholdProfile"]:::cmd
    E_threshold_profile_changed(["threshold_profile_changed"]):::evt
  end
  R_RM_FRAUD_STATS[("RM-FRAUD-STATS")]:::rm
  R_RM_GEO_HEATMAP[("RM-GEO-HEATMAP")]:::rm
  R_RM_RULE_EFFECTIVENESS[("RM-RULE-EFFECTIVENESS")]:::rm
  R_RM_CASE_TIMELINE[("RM-CASE-TIMELINE")]:::rm
  A_risk_director(["risk-director"]):::act
  T_ComputeScore["system: transaction-ingestion"]:::act
  A_fraud_analyst(["fraud-analyst"]):::act
  P_PO_ALERT_RAISE{"PO-ALERT-RAISE"}:::pol
  P_PO_DECLINE_NOTICE{"PO-DECLINE-NOTICE"}:::pol
  P_PO_STEPUP_FAIL_NOTICE{"PO-STEPUP-FAIL-NOTICE"}:::pol
  G_step_up_failed(["step_up_failed<br/>stage: stepup"]):::ghost
  G_step_up_timed_out(["step_up_timed_out<br/>stage: stepup"]):::ghost
  P_PO_NOTIFY_DECISION{"PO-NOTIFY-DECISION"}:::pol
  GC_SendNotification["SendNotification<br/>stage: notification"]:::ghost
  P_PO_ALERT_TO_SAGA{"PO-ALERT-TO-SAGA"}:::pol
  GC_StartInvestigationSaga["StartInvestigationSaga<br/>stage: saga"]:::ghost
  P_PO_STEPUP{"PO-STEPUP"}:::pol
  GC_RequestStepUp["RequestStepUp<br/>stage: stepup"]:::ghost
  P_PO_PROFILE_DECISION{"PO-PROFILE-DECISION"}:::pol
  GC_UpdateCustomerProfile["UpdateCustomerProfile<br/>stage: profile"]:::ghost
  P_PO_DEVICE{"PO-DEVICE"}:::pol
  GC_RegisterDevice["RegisterDevice<br/>stage: profile"]:::ghost
  C_ComputeScore --> E_risk_decision_made
  E_risk_decision_made --> R_RM_FRAUD_STATS
  E_risk_decision_made --> R_RM_GEO_HEATMAP
  C_ComputeScore --> E_decision_degraded
  C_RaiseFraudAlert --> E_fraud_alert_raised
  E_fraud_alert_raised --> R_RM_RULE_EFFECTIVENESS
  E_fraud_alert_raised --> R_RM_CASE_TIMELINE
  C_RequestDecisionNotice --> E_decision_notice_requested
  C_ExplainDecision --> E_risk_explanation_accessed
  C_ChangeThresholdProfile --> E_threshold_profile_changed
  A_risk_director --> C_ChangeThresholdProfile
  T_ComputeScore --> C_ComputeScore
  A_fraud_analyst --> C_ExplainDecision
  P_PO_ALERT_RAISE --> C_RaiseFraudAlert
  E_risk_decision_made --> P_PO_ALERT_RAISE
  P_PO_DECLINE_NOTICE --> C_RequestDecisionNotice
  E_risk_decision_made --> P_PO_DECLINE_NOTICE
  P_PO_STEPUP_FAIL_NOTICE --> C_RequestDecisionNotice
  G_step_up_failed --> P_PO_STEPUP_FAIL_NOTICE
  G_step_up_timed_out --> P_PO_STEPUP_FAIL_NOTICE
  E_decision_notice_requested --> P_PO_NOTIFY_DECISION
  P_PO_NOTIFY_DECISION --> GC_SendNotification
  E_fraud_alert_raised --> P_PO_ALERT_TO_SAGA
  P_PO_ALERT_TO_SAGA --> GC_StartInvestigationSaga
  E_risk_decision_made --> P_PO_STEPUP
  P_PO_STEPUP --> GC_RequestStepUp
  E_risk_decision_made --> P_PO_PROFILE_DECISION
  P_PO_PROFILE_DECISION --> GC_UpdateCustomerProfile
  E_risk_decision_made --> P_PO_DEVICE
  P_PO_DEVICE --> GC_RegisterDevice
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
