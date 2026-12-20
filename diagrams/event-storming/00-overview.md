# Event Storming: overview of aggregates, policies and read models

Generated from configs/events/event-model.yaml. Arrows labelled PO-... are policies (when an event of one aggregate happens, a command runs on another). Dashed arrows are saga steps.

```mermaid
flowchart LR
  subgraph SV_transaction_ingestion["transaction-ingestion"]
    AGG_Transaction["Transaction<br/>6 events"]:::agg
    AGG_LegacyBridge["LegacyBridge<br/>2 events"]:::agg
  end
  subgraph SV_rule_engine["rule-engine"]
    AGG_RuleEvaluation["RuleEvaluation<br/>2 events"]:::agg
    AGG_Rule["Rule<br/>10 events"]:::agg
  end
  subgraph SV_anomaly_detection["anomaly-detection"]
    AGG_ModelScoring["ModelScoring<br/>2 events"]:::agg
    AGG_Model["Model<br/>10 events"]:::agg
  end
  subgraph SV_graph_analysis["graph-analysis"]
    AGG_FraudGraph["FraudGraph<br/>4 events"]:::agg
  end
  subgraph SV_feature_store["feature-store"]
    AGG_FeatureSet["FeatureSet<br/>3 events"]:::agg
  end
  subgraph SV_risk_scoring["risk-scoring"]
    AGG_RiskDecision["RiskDecision<br/>5 events"]:::agg
    AGG_ThresholdProfile["ThresholdProfile<br/>1 events"]:::agg
    AGG_StepUpChallenge["StepUpChallenge<br/>4 events"]:::agg
  end
  subgraph SV_customer_profile["customer-profile"]
    AGG_CustomerProfile["CustomerProfile<br/>3 events"]:::agg
  end
  subgraph SV_reference_data["reference-data"]
    AGG_ReferenceList["ReferenceList<br/>2 events"]:::agg
  end
  subgraph SV_case_management["case-management"]
    AGG_FraudCase["FraudCase<br/>11 events"]:::agg
    AGG_CardAction["CardAction<br/>12 events"]:::agg
    AGG_Chargeback["Chargeback<br/>3 events"]:::agg
    AGG_FraudInvestigationSaga["FraudInvestigationSaga<br/>5 events"]:::agg
    AGG_CardBlockingSaga["CardBlockingSaga<br/>4 events"]:::agg
  end
  subgraph SV_notification["notification"]
    AGG_Notification["Notification<br/>5 events"]:::agg
  end
  subgraph SV_audit_compliance["audit-compliance"]
    AGG_AuditChain["AuditChain<br/>6 events"]:::agg
    AGG_AuditMaintenance["AuditMaintenance<br/>4 events"]:::agg
    AGG_RegulatoryReport["RegulatoryReport<br/>2 events"]:::agg
    AGG_DataSubject["DataSubject<br/>5 events"]:::agg
  end
  subgraph SV_analytics["analytics"]
    AGG_ModelPerformanceReport["ModelPerformanceReport<br/>2 events"]:::agg
  end
  subgraph SV_api_gateway["api-gateway"]
    AGG_ApiClient["ApiClient<br/>4 events"]:::agg
  end
  RM_RM_FRAUD_STATS[("RM-FRAUD-STATS")]:::rm
  RM_RM_GEO_HEATMAP[("RM-GEO-HEATMAP")]:::rm
  RM_RM_RULE_EFFECTIVENESS[("RM-RULE-EFFECTIVENESS")]:::rm
  RM_RM_MODEL_PERFORMANCE[("RM-MODEL-PERFORMANCE")]:::rm
  RM_RM_CASE_BACKLOG[("RM-CASE-BACKLOG")]:::rm
  RM_RM_CASE_TIMELINE[("RM-CASE-TIMELINE")]:::rm
  AGG_Transaction -->|"PO-LEGACY-PARALLEL"| AGG_LegacyBridge
  AGG_Transaction -->|"PO-SHADOW"| AGG_RuleEvaluation
  AGG_Transaction -->|"PO-GRAPH-UPDATE"| AGG_FraudGraph
  AGG_CustomerProfile -->|"PO-GRAPH-IDENTITY"| AGG_FraudGraph
  AGG_Transaction -->|"PO-FEATURES"| AGG_FeatureSet
  AGG_RiskDecision -->|"PO-ALERT-RAISE"| AGG_RiskDecision
  AGG_RiskDecision -->|"PO-DECLINE-NOTICE"| AGG_RiskDecision
  AGG_RiskDecision -->|"PO-STEPUP"| AGG_StepUpChallenge
  AGG_StepUpChallenge -->|"PO-STEPUP-FAIL-NOTICE"| AGG_RiskDecision
  AGG_RiskDecision -->|"PO-ALERT-TO-SAGA"| AGG_FraudInvestigationSaga
  AGG_RiskDecision -->|"PO-PROFILE-DECISION"| AGG_CustomerProfile
  AGG_RiskDecision -->|"PO-DEVICE"| AGG_CustomerProfile
  AGG_FraudCase -->|"PO-PROFILE-CASE"| AGG_CustomerProfile
  AGG_FraudCase -->|"PO-GRAPH-LABEL"| AGG_FraudGraph
  AGG_Chargeback -->|"PO-GRAPH-LABEL-CB"| AGG_FraudGraph
  AGG_RiskDecision -->|"PO-NOTIFY-DECISION"| AGG_Notification
  AGG_FraudCase -->|"PO-NOTIFY-CASE"| AGG_Notification
  AGG_Notification -->|"PO-COMMS-HISTORY"| AGG_FraudCase
  AGG_CustomerProfile -->|"PO-FEATURE-PROFILE"| AGG_FeatureSet
  AGG_FraudCase -->|"PO-ESCALATE"| AGG_FraudCase
  AGG_ReferenceList -->|"PO-WATCHLIST"| AGG_ReferenceList
  AGG_ReferenceList -->|"PO-REF-INGESTION"| SV_transaction_ingestion
  AGG_ReferenceList -->|"PO-REF-RULES"| SV_rule_engine
  AGG_ReferenceList -->|"PO-REF-RISK"| SV_risk_scoring
  AGG_Rule -->|"PO-ACTIVATE"| AGG_Rule
  AGG_FraudCase -->|"PO-RULE-LABELS"| SV_rule_engine
  AGG_Chargeback -->|"PO-RULE-LABELS"| SV_rule_engine
  AGG_Model -->|"PO-DRIFT-RETRAIN"| AGG_Model
  AGG_Model -->|"PO-VALIDATE"| AGG_Model
  AGG_Model -->|"PO-CHALLENGER"| AGG_Model
  AGG_Model -->|"PO-PROMOTE-CANARY"| AGG_Model
  AGG_Model -->|"PO-PROMOTE-CHAMPION"| AGG_Model
  AGG_AuditChain -->|"PO-AUDIT-APPEND"| AGG_AuditChain
  AGG_AuditChain -->|"PO-AUDIT-GAP"| AGG_AuditChain
  AGG_DataSubject -->|"PO-RETENTION"| AGG_DataSubject
  AGG_DataSubject -->|"PO-ERASURE"| AGG_DataSubject
  AGG_DataSubject -->|"PO-ERASURE-CLEARED"| AGG_DataSubject
  AGG_AuditMaintenance -->|"PO-AUDIT-MAINT-EXECUTE"| AGG_AuditMaintenance
  AGG_FraudInvestigationSaga -.->|"saga step"| AGG_FraudCase
  AGG_CardBlockingSaga -.->|"saga step"| AGG_FraudCase
  AGG_FraudInvestigationSaga -.->|"saga step"| AGG_CardAction
  AGG_CardBlockingSaga -.->|"saga step"| AGG_CardAction
  AGG_FraudInvestigationSaga -.->|"saga step"| AGG_Chargeback
  AGG_FraudInvestigationSaga -.->|"saga step"| AGG_CardBlockingSaga
  AGG_CardBlockingSaga -.->|"saga step"| AGG_CustomerProfile
  AGG_RiskDecision --> RM_RM_FRAUD_STATS
  AGG_RiskDecision --> RM_RM_GEO_HEATMAP
  AGG_Transaction --> RM_RM_GEO_HEATMAP
  AGG_RuleEvaluation --> RM_RM_RULE_EFFECTIVENESS
  AGG_RiskDecision --> RM_RM_RULE_EFFECTIVENESS
  AGG_FraudCase --> RM_RM_RULE_EFFECTIVENESS
  AGG_Chargeback --> RM_RM_RULE_EFFECTIVENESS
  AGG_ModelScoring --> RM_RM_MODEL_PERFORMANCE
  AGG_FraudCase --> RM_RM_MODEL_PERFORMANCE
  AGG_Chargeback --> RM_RM_MODEL_PERFORMANCE
  AGG_ModelPerformanceReport --> RM_RM_MODEL_PERFORMANCE
  AGG_FraudCase --> RM_RM_CASE_BACKLOG
  AGG_RiskDecision --> RM_RM_CASE_TIMELINE
  AGG_FraudCase --> RM_RM_CASE_TIMELINE
  AGG_CardAction --> RM_RM_CASE_TIMELINE
  AGG_Notification --> RM_RM_CASE_TIMELINE
  AGG_Chargeback --> RM_RM_CASE_TIMELINE
  AGG_FraudInvestigationSaga --> RM_RM_CASE_TIMELINE
  AGG_CardBlockingSaga --> RM_RM_CASE_TIMELINE
  classDef agg fill:#fff3a3,stroke:#a89500,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
```
