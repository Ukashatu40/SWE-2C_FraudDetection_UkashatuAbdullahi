# Event Storming: Transaction ingestion and enrichment

Generated from configs/events/event-model.yaml. 8 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_Transaction["Aggregate: Transaction (transaction-ingestion)"]
    C_SubmitTransaction["SubmitTransaction"]:::cmd
    C_EnrichTransaction["EnrichTransaction"]:::cmd
    C_ReturnDecision["ReturnDecision"]:::cmd
    E_transaction_received(["transaction_received<br/>fraud.transactions.raw"]):::evt
    E_transaction_rejected(["transaction_rejected"]):::evt
    E_duplicate_submission_replayed(["duplicate_submission_replayed"]):::evt
    E_transaction_enriched(["transaction_enriched<br/>fraud.transactions.enriched"]):::evt
    E_enrichment_degraded(["enrichment_degraded"]):::evt
    E_transaction_decision_returned(["transaction_decision_returned"]):::evt
  end
  subgraph AG_LegacyBridge["Aggregate: LegacyBridge (transaction-ingestion)"]
    C_ForwardToLegacy["ForwardToLegacy"]:::cmd
    C_CompareWithLegacyDecision["CompareWithLegacyDecision"]:::cmd
    E_legacy_transaction_forwarded(["legacy_transaction_forwarded"]):::evt
    E_legacy_decision_compared(["legacy_decision_compared"]):::evt
  end
  X_card_network{{"card-network"}}:::ext
  X_third_party_enrichment{{"third-party-enrichment"}}:::ext
  R_RM_GEO_HEATMAP[("RM-GEO-HEATMAP")]:::rm
  X_legacy_monolith{{"legacy-monolith"}}:::ext
  T_EnrichTransaction["system: transaction-ingestion"]:::act
  P_PO_LEGACY_PARALLEL{"PO-LEGACY-PARALLEL"}:::pol
  T_ReturnDecision["system: transaction-ingestion"]:::act
  A_acquirer_client(["acquirer-client"]):::act
  P_PO_SHADOW{"PO-SHADOW"}:::pol
  GC_EvaluateShadowRules["EvaluateShadowRules<br/>stage: detection"]:::ghost
  P_PO_GRAPH_UPDATE{"PO-GRAPH-UPDATE"}:::pol
  GC_UpdateGraph["UpdateGraph<br/>stage: detection"]:::ghost
  P_PO_FEATURES{"PO-FEATURES"}:::pol
  GC_UpdateRealtimeFeatures["UpdateRealtimeFeatures<br/>stage: detection"]:::ghost
  C_SubmitTransaction --> E_transaction_received
  E_transaction_received -.-> X_card_network
  C_SubmitTransaction --> E_transaction_rejected
  C_SubmitTransaction --> E_duplicate_submission_replayed
  C_EnrichTransaction --> E_transaction_enriched
  E_transaction_enriched -.-> X_third_party_enrichment
  E_transaction_enriched --> R_RM_GEO_HEATMAP
  C_EnrichTransaction --> E_enrichment_degraded
  C_ReturnDecision --> E_transaction_decision_returned
  C_ForwardToLegacy --> E_legacy_transaction_forwarded
  E_legacy_transaction_forwarded -.-> X_legacy_monolith
  C_CompareWithLegacyDecision --> E_legacy_decision_compared
  E_legacy_decision_compared -.-> X_legacy_monolith
  X_legacy_monolith --> C_CompareWithLegacyDecision
  T_EnrichTransaction --> C_EnrichTransaction
  P_PO_LEGACY_PARALLEL --> C_ForwardToLegacy
  E_transaction_received --> P_PO_LEGACY_PARALLEL
  T_ReturnDecision --> C_ReturnDecision
  A_acquirer_client --> C_SubmitTransaction
  E_transaction_enriched --> P_PO_SHADOW
  P_PO_SHADOW --> GC_EvaluateShadowRules
  E_transaction_enriched --> P_PO_GRAPH_UPDATE
  P_PO_GRAPH_UPDATE --> GC_UpdateGraph
  E_transaction_enriched --> P_PO_FEATURES
  P_PO_FEATURES --> GC_UpdateRealtimeFeatures
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
