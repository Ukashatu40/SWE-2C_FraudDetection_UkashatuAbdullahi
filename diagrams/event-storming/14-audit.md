# Event Storming: Audit and compliance

Generated from configs/events/event-model.yaml. 17 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_AuditChain["Aggregate: AuditChain (audit-compliance)"]
    C_AppendAuditEntry["AppendAuditEntry"]:::cmd
    C_DetectAuditGap["DetectAuditGap"]:::cmd
    C_RaiseAuditIntegrityAlert["RaiseAuditIntegrityAlert"]:::cmd
    C_VerifyAuditChain["VerifyAuditChain"]:::cmd
    C_QueryAudit["QueryAudit"]:::cmd
    E_audit_event_recorded(["audit_event_recorded<br/>fraud.audit.events"]):::evt
    E_audit_entry_appended(["audit_entry_appended"]):::evt
    E_audit_gap_detected(["audit_gap_detected"]):::evt
    E_audit_integrity_alert_raised(["audit_integrity_alert_raised"]):::evt
    E_audit_chain_verified(["audit_chain_verified"]):::evt
    E_audit_queried(["audit_queried"]):::evt
  end
  subgraph AG_RegulatoryReport["Aggregate: RegulatoryReport (audit-compliance)"]
    C_GenerateRegulatoryReport["GenerateRegulatoryReport"]:::cmd
    C_SubmitRegulatoryReport["SubmitRegulatoryReport"]:::cmd
    E_regulatory_report_generated(["regulatory_report_generated"]):::evt
    E_regulatory_report_submitted(["regulatory_report_submitted"]):::evt
  end
  subgraph AG_DataSubject["Aggregate: DataSubject (audit-compliance)"]
    C_ReceiveErasureRequest["ReceiveErasureRequest"]:::cmd
    C_ExpireRetention["ExpireRetention"]:::cmd
    C_PseudonymiseSubject["PseudonymiseSubject"]:::cmd
    C_AssessErasureRequest["AssessErasureRequest"]:::cmd
    E_erasure_request_received(["erasure_request_received"]):::evt
    E_retention_period_expired(["retention_period_expired"]):::evt
    E_subject_pseudonymised(["subject_pseudonymised"]):::evt
    E_erasure_request_deferred(["erasure_request_deferred"]):::evt
    E_erasure_request_cleared(["erasure_request_cleared"]):::evt
  end
  subgraph AG_AuditMaintenance["Aggregate: AuditMaintenance (audit-compliance)"]
    C_RequestAuditMaintenance["RequestAuditMaintenance"]:::cmd
    C_ApproveAuditMaintenance["ApproveAuditMaintenance"]:::cmd
    C_ExecuteAuditMaintenance["ExecuteAuditMaintenance"]:::cmd
    C_ExpireAuditMaintenance["ExpireAuditMaintenance"]:::cmd
    E_audit_maintenance_requested(["audit_maintenance_requested"]):::evt
    E_audit_maintenance_approved(["audit_maintenance_approved"]):::evt
    E_audit_maintenance_executed(["audit_maintenance_executed"]):::evt
    E_audit_maintenance_expired(["audit_maintenance_expired"]):::evt
  end
  X_regulatory_reporting{{"regulatory-reporting"}}:::ext
  P_PO_AUDIT_APPEND{"PO-AUDIT-APPEND"}:::pol
  A_compliance_auditor(["compliance-auditor"]):::act
  P_PO_ERASURE{"PO-ERASURE"}:::pol
  T_DetectAuditGap["system: audit-compliance"]:::act
  P_PO_AUDIT_MAINT_EXECUTE{"PO-AUDIT-MAINT-EXECUTE"}:::pol
  T_ExpireAuditMaintenance["schedule: approval expiry"]:::act
  T_ExpireRetention["schedule: daily"]:::act
  T_GenerateRegulatoryReport["schedule: reporting calendar"]:::act
  P_PO_RETENTION{"PO-RETENTION"}:::pol
  P_PO_ERASURE_CLEARED{"PO-ERASURE-CLEARED"}:::pol
  P_PO_AUDIT_GAP{"PO-AUDIT-GAP"}:::pol
  A_platform_sre(["platform-sre"]):::act
  T_VerifyAuditChain["schedule: hourly"]:::act
  C_AppendAuditEntry --> E_audit_event_recorded
  C_AppendAuditEntry --> E_audit_entry_appended
  C_DetectAuditGap --> E_audit_gap_detected
  C_RaiseAuditIntegrityAlert --> E_audit_integrity_alert_raised
  C_VerifyAuditChain --> E_audit_chain_verified
  C_GenerateRegulatoryReport --> E_regulatory_report_generated
  C_SubmitRegulatoryReport --> E_regulatory_report_submitted
  E_regulatory_report_submitted -.-> X_regulatory_reporting
  C_ReceiveErasureRequest --> E_erasure_request_received
  C_ExpireRetention --> E_retention_period_expired
  C_PseudonymiseSubject --> E_subject_pseudonymised
  C_QueryAudit --> E_audit_queried
  C_RequestAuditMaintenance --> E_audit_maintenance_requested
  C_ApproveAuditMaintenance --> E_audit_maintenance_approved
  C_ExecuteAuditMaintenance --> E_audit_maintenance_executed
  C_ExpireAuditMaintenance --> E_audit_maintenance_expired
  C_AssessErasureRequest --> E_erasure_request_deferred
  C_AssessErasureRequest --> E_erasure_request_cleared
  P_PO_AUDIT_APPEND --> C_AppendAuditEntry
  E_audit_event_recorded --> P_PO_AUDIT_APPEND
  A_compliance_auditor --> C_ApproveAuditMaintenance
  P_PO_ERASURE --> C_AssessErasureRequest
  E_erasure_request_received --> P_PO_ERASURE
  T_DetectAuditGap --> C_DetectAuditGap
  P_PO_AUDIT_MAINT_EXECUTE --> C_ExecuteAuditMaintenance
  E_audit_maintenance_approved --> P_PO_AUDIT_MAINT_EXECUTE
  T_ExpireAuditMaintenance --> C_ExpireAuditMaintenance
  T_ExpireRetention --> C_ExpireRetention
  T_GenerateRegulatoryReport --> C_GenerateRegulatoryReport
  P_PO_RETENTION --> C_PseudonymiseSubject
  E_retention_period_expired --> P_PO_RETENTION
  P_PO_ERASURE_CLEARED --> C_PseudonymiseSubject
  E_erasure_request_cleared --> P_PO_ERASURE_CLEARED
  A_compliance_auditor --> C_QueryAudit
  P_PO_AUDIT_GAP --> C_RaiseAuditIntegrityAlert
  E_audit_gap_detected --> P_PO_AUDIT_GAP
  A_compliance_auditor --> C_ReceiveErasureRequest
  A_platform_sre --> C_RequestAuditMaintenance
  A_compliance_auditor --> C_SubmitRegulatoryReport
  T_VerifyAuditChain --> C_VerifyAuditChain
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
