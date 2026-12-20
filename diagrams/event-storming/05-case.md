# Event Storming: Case management

Generated from configs/events/event-model.yaml. 11 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_FraudCase["Aggregate: FraudCase (case-management)"]
    C_CreateCase["CreateCase"]:::cmd
    C_AssignCase["AssignCase"]:::cmd
    C_StartInvestigation["StartInvestigation"]:::cmd
    C_CheckAccountStatus["CheckAccountStatus"]:::cmd
    C_CheckCaseSla["CheckCaseSla"]:::cmd
    C_EscalateCase["EscalateCase"]:::cmd
    C_ResolveCase["ResolveCase"]:::cmd
    C_ReopenCase["ReopenCase"]:::cmd
    C_RequestCaseNotice["RequestCaseNotice"]:::cmd
    C_RecordCommunication["RecordCommunication"]:::cmd
    C_CancelCase["CancelCase"]:::cmd
    E_case_created(["case_created<br/>fraud.cases.events"]):::evt
    E_case_assigned(["case_assigned<br/>fraud.cases.events"]):::evt
    E_case_investigation_started(["case_investigation_started<br/>fraud.cases.events"]):::evt
    E_account_status_retrieved(["account_status_retrieved"]):::evt
    E_case_sla_breached(["case_sla_breached"]):::evt
    E_case_escalated(["case_escalated<br/>fraud.cases.events"]):::evt
    E_case_resolved(["case_resolved<br/>fraud.cases.events"]):::evt
    E_case_reopened(["case_reopened<br/>fraud.cases.events"]):::evt
    E_case_notice_requested(["case_notice_requested<br/>fraud.notifications"]):::evt
    E_communication_recorded(["communication_recorded"]):::evt
    E_case_cancelled(["case_cancelled<br/>fraud.cases.events"]):::evt
  end
  R_RM_CASE_BACKLOG[("RM-CASE-BACKLOG")]:::rm
  R_RM_CASE_TIMELINE[("RM-CASE-TIMELINE")]:::rm
  X_core_banking{{"core-banking"}}:::ext
  R_RM_RULE_EFFECTIVENESS[("RM-RULE-EFFECTIVENESS")]:::rm
  R_RM_MODEL_PERFORMANCE[("RM-MODEL-PERFORMANCE")]:::rm
  T_AssignCase["saga: FraudInvestigationSaga"]:::act
  T_CancelCase["saga: FraudInvestigationSaga"]:::act
  A_fraud_analyst(["fraud-analyst"]):::act
  T_CheckCaseSla["schedule: every minute"]:::act
  T_CreateCase["saga: FraudInvestigationSaga"]:::act
  P_PO_ESCALATE{"PO-ESCALATE"}:::pol
  P_PO_COMMS_HISTORY{"PO-COMMS-HISTORY"}:::pol
  G_notification_sent(["notification_sent<br/>stage: notification"]):::ghost
  G_notification_delivered(["notification_delivered<br/>stage: notification"]):::ghost
  G_notification_failed(["notification_failed<br/>stage: notification"]):::ghost
  T_RequestCaseNotice["saga: FraudInvestigationSaga or CardBlockingSaga"]:::act
  P_PO_NOTIFY_CASE{"PO-NOTIFY-CASE"}:::pol
  GC_SendNotification["SendNotification<br/>stage: notification"]:::ghost
  P_PO_PROFILE_CASE{"PO-PROFILE-CASE"}:::pol
  GC_UpdateCustomerProfile["UpdateCustomerProfile<br/>stage: profile"]:::ghost
  P_PO_GRAPH_LABEL{"PO-GRAPH-LABEL"}:::pol
  GC_ApplyFraudLabel["ApplyFraudLabel<br/>stage: detection"]:::ghost
  P_PO_RULE_LABELS{"PO-RULE-LABELS"}:::pol
  GC_RecordRuleOutcome["RecordRuleOutcome<br/>silent command"]:::ghost
  C_CreateCase --> E_case_created
  E_case_created --> R_RM_CASE_BACKLOG
  E_case_created --> R_RM_CASE_TIMELINE
  C_AssignCase --> E_case_assigned
  E_case_assigned --> R_RM_CASE_BACKLOG
  E_case_assigned --> R_RM_CASE_TIMELINE
  C_StartInvestigation --> E_case_investigation_started
  E_case_investigation_started --> R_RM_CASE_TIMELINE
  C_CheckAccountStatus --> E_account_status_retrieved
  E_account_status_retrieved -.-> X_core_banking
  E_account_status_retrieved --> R_RM_CASE_TIMELINE
  C_CheckCaseSla --> E_case_sla_breached
  C_EscalateCase --> E_case_escalated
  E_case_escalated --> R_RM_CASE_BACKLOG
  E_case_escalated --> R_RM_CASE_TIMELINE
  C_ResolveCase --> E_case_resolved
  E_case_resolved --> R_RM_RULE_EFFECTIVENESS
  E_case_resolved --> R_RM_MODEL_PERFORMANCE
  E_case_resolved --> R_RM_CASE_BACKLOG
  E_case_resolved --> R_RM_CASE_TIMELINE
  C_ReopenCase --> E_case_reopened
  E_case_reopened --> R_RM_CASE_BACKLOG
  C_RequestCaseNotice --> E_case_notice_requested
  C_RecordCommunication --> E_communication_recorded
  C_CancelCase --> E_case_cancelled
  E_case_cancelled --> R_RM_CASE_BACKLOG
  E_case_cancelled --> R_RM_CASE_TIMELINE
  T_AssignCase --> C_AssignCase
  T_CancelCase --> C_CancelCase
  A_fraud_analyst --> C_CheckAccountStatus
  T_CheckCaseSla --> C_CheckCaseSla
  T_CreateCase --> C_CreateCase
  P_PO_ESCALATE --> C_EscalateCase
  E_case_sla_breached --> P_PO_ESCALATE
  P_PO_COMMS_HISTORY --> C_RecordCommunication
  G_notification_sent --> P_PO_COMMS_HISTORY
  G_notification_delivered --> P_PO_COMMS_HISTORY
  G_notification_failed --> P_PO_COMMS_HISTORY
  A_fraud_analyst --> C_ReopenCase
  T_RequestCaseNotice --> C_RequestCaseNotice
  A_fraud_analyst --> C_ResolveCase
  A_fraud_analyst --> C_StartInvestigation
  E_case_notice_requested --> P_PO_NOTIFY_CASE
  P_PO_NOTIFY_CASE --> GC_SendNotification
  E_case_resolved --> P_PO_PROFILE_CASE
  P_PO_PROFILE_CASE --> GC_UpdateCustomerProfile
  E_case_resolved --> P_PO_GRAPH_LABEL
  P_PO_GRAPH_LABEL --> GC_ApplyFraudLabel
  E_case_resolved --> P_PO_RULE_LABELS
  P_PO_RULE_LABELS --> GC_RecordRuleOutcome
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
