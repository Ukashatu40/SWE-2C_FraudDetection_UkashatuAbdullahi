# Event Storming: Detection signals

Generated from configs/events/event-model.yaml. 11 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_RuleEvaluation["Aggregate: RuleEvaluation (rule-engine)"]
    C_EvaluateRules["EvaluateRules"]:::cmd
    C_EvaluateShadowRules["EvaluateShadowRules"]:::cmd
    E_rule_evaluated(["rule_evaluated<br/>fraud.rules.evaluations"]):::evt
    E_rule_shadow_evaluated(["rule_shadow_evaluated<br/>fraud.rules.evaluations"]):::evt
  end
  subgraph AG_ModelScoring["Aggregate: ModelScoring (anomaly-detection)"]
    C_ScoreTransaction["ScoreTransaction"]:::cmd
    C_ScoreWithChallenger["ScoreWithChallenger"]:::cmd
    E_ml_scored(["ml_scored<br/>fraud.ml.scores"]):::evt
    E_challenger_scored(["challenger_scored<br/>fraud.ml.scores"]):::evt
  end
  subgraph AG_FraudGraph["Aggregate: FraudGraph (graph-analysis)"]
    C_UpdateGraph["UpdateGraph"]:::cmd
    C_AnalyseRelationships["AnalyseRelationships"]:::cmd
    C_RefreshCommunityScores["RefreshCommunityScores"]:::cmd
    C_ApplyFraudLabel["ApplyFraudLabel"]:::cmd
    E_graph_updated(["graph_updated"]):::evt
    E_graph_signals_computed(["graph_signals_computed<br/>fraud.graph.signals"]):::evt
    E_community_scores_refreshed(["community_scores_refreshed"]):::evt
    E_fraud_label_applied(["fraud_label_applied"]):::evt
  end
  subgraph AG_FeatureSet["Aggregate: FeatureSet (feature-store)"]
    C_UpdateRealtimeFeatures["UpdateRealtimeFeatures"]:::cmd
    C_RefreshProfileFeatures["RefreshProfileFeatures"]:::cmd
    C_LoadBatchFeatures["LoadBatchFeatures"]:::cmd
    E_realtime_features_updated(["realtime_features_updated"]):::evt
    E_profile_features_refreshed(["profile_features_refreshed"]):::evt
    E_batch_features_loaded(["batch_features_loaded"]):::evt
  end
  R_RM_RULE_EFFECTIVENESS[("RM-RULE-EFFECTIVENESS")]:::rm
  R_RM_MODEL_PERFORMANCE[("RM-MODEL-PERFORMANCE")]:::rm
  T_AnalyseRelationships["system: risk-scoring"]:::act
  P_PO_GRAPH_LABEL{"PO-GRAPH-LABEL"}:::pol
  G_case_resolved(["case_resolved<br/>stage: case"]):::ghost
  P_PO_GRAPH_LABEL_CB{"PO-GRAPH-LABEL-CB"}:::pol
  G_chargeback_outcome_received(["chargeback_outcome_received<br/>stage: chargeback"]):::ghost
  T_EvaluateRules["system: risk-scoring"]:::act
  P_PO_SHADOW{"PO-SHADOW"}:::pol
  G_transaction_enriched(["transaction_enriched<br/>stage: ingestion"]):::ghost
  T_LoadBatchFeatures["schedule: midnight"]:::act
  T_RefreshCommunityScores["schedule: nightly"]:::act
  P_PO_FEATURE_PROFILE{"PO-FEATURE-PROFILE"}:::pol
  G_customer_profile_updated(["customer_profile_updated<br/>stage: profile"]):::ghost
  T_ScoreTransaction["system: risk-scoring"]:::act
  T_ScoreWithChallenger["system: risk-scoring"]:::act
  P_PO_GRAPH_UPDATE{"PO-GRAPH-UPDATE"}:::pol
  P_PO_GRAPH_IDENTITY{"PO-GRAPH-IDENTITY"}:::pol
  P_PO_FEATURES{"PO-FEATURES"}:::pol
  C_EvaluateRules --> E_rule_evaluated
  E_rule_evaluated --> R_RM_RULE_EFFECTIVENESS
  C_EvaluateShadowRules --> E_rule_shadow_evaluated
  C_ScoreTransaction --> E_ml_scored
  E_ml_scored --> R_RM_MODEL_PERFORMANCE
  C_ScoreWithChallenger --> E_challenger_scored
  E_challenger_scored --> R_RM_MODEL_PERFORMANCE
  C_UpdateGraph --> E_graph_updated
  C_AnalyseRelationships --> E_graph_signals_computed
  C_RefreshCommunityScores --> E_community_scores_refreshed
  C_ApplyFraudLabel --> E_fraud_label_applied
  C_UpdateRealtimeFeatures --> E_realtime_features_updated
  C_RefreshProfileFeatures --> E_profile_features_refreshed
  C_LoadBatchFeatures --> E_batch_features_loaded
  T_AnalyseRelationships --> C_AnalyseRelationships
  P_PO_GRAPH_LABEL --> C_ApplyFraudLabel
  G_case_resolved --> P_PO_GRAPH_LABEL
  P_PO_GRAPH_LABEL_CB --> C_ApplyFraudLabel
  G_chargeback_outcome_received --> P_PO_GRAPH_LABEL_CB
  T_EvaluateRules --> C_EvaluateRules
  P_PO_SHADOW --> C_EvaluateShadowRules
  G_transaction_enriched --> P_PO_SHADOW
  T_LoadBatchFeatures --> C_LoadBatchFeatures
  T_RefreshCommunityScores --> C_RefreshCommunityScores
  P_PO_FEATURE_PROFILE --> C_RefreshProfileFeatures
  G_customer_profile_updated --> P_PO_FEATURE_PROFILE
  T_ScoreTransaction --> C_ScoreTransaction
  T_ScoreWithChallenger --> C_ScoreWithChallenger
  P_PO_GRAPH_UPDATE --> C_UpdateGraph
  G_transaction_enriched --> P_PO_GRAPH_UPDATE
  P_PO_GRAPH_IDENTITY --> C_UpdateGraph
  G_customer_profile_updated --> P_PO_GRAPH_IDENTITY
  P_PO_FEATURES --> C_UpdateRealtimeFeatures
  G_transaction_enriched --> P_PO_FEATURES
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
