# Event Storming: Reference data

Generated from configs/events/event-model.yaml. 2 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_ReferenceList["Aggregate: ReferenceList (reference-data)"]
    C_PublishReferenceUpdate["PublishReferenceUpdate"]:::cmd
    C_AddWatchlistEntry["AddWatchlistEntry"]:::cmd
    E_reference_data_updated(["reference_data_updated<br/>fraud.reference.updates"]):::evt
    E_watchlist_entry_added(["watchlist_entry_added"]):::evt
  end
  X_card_network{{"card-network"}}:::ext
  A_reference_data_steward(["reference-data-steward"]):::act
  P_PO_WATCHLIST{"PO-WATCHLIST"}:::pol
  P_PO_REF_INGESTION{"PO-REF-INGESTION"}:::pol
  GC_RefreshReferenceCacheIngestion["RefreshReferenceCacheIngestion<br/>silent command"]:::ghost
  P_PO_REF_RULES{"PO-REF-RULES"}:::pol
  GC_RefreshReferenceCacheRules["RefreshReferenceCacheRules<br/>silent command"]:::ghost
  P_PO_REF_RISK{"PO-REF-RISK"}:::pol
  GC_RefreshReferenceCacheRisk["RefreshReferenceCacheRisk<br/>silent command"]:::ghost
  C_PublishReferenceUpdate --> E_reference_data_updated
  C_AddWatchlistEntry --> E_watchlist_entry_added
  E_watchlist_entry_added -.-> X_card_network
  X_card_network --> C_AddWatchlistEntry
  A_reference_data_steward --> C_PublishReferenceUpdate
  P_PO_WATCHLIST --> C_PublishReferenceUpdate
  E_watchlist_entry_added --> P_PO_WATCHLIST
  E_reference_data_updated --> P_PO_REF_INGESTION
  P_PO_REF_INGESTION --> GC_RefreshReferenceCacheIngestion
  E_reference_data_updated --> P_PO_REF_RULES
  P_PO_REF_RULES --> GC_RefreshReferenceCacheRules
  E_reference_data_updated --> P_PO_REF_RISK
  P_PO_REF_RISK --> GC_RefreshReferenceCacheRisk
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
