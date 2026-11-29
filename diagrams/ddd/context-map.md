# DDD context map

Arrows point from upstream to downstream. Patterns per p.5. Detail in docs/03-architecture/bounded-contexts.md.

```mermaid
flowchart LR
  classDef ctx fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  classDef sk fill:#f5e6a8,stroke:#a89500,color:#000

  TI["Transaction Ingestion"]:::ctx
  FA["Fraud Analysis<br/>rule-engine, anomaly-detection, graph-analysis"]:::ctx
  RS["Risk Scoring"]:::ctx
  CM["Case Management"]:::ctx
  NT["Notification"]:::ctx
  AU["Audit and Compliance"]:::ctx
  CP["Customer Profile<br/>customer-profile, feature-store"]:::ctx
  RD["Reference Data"]:::ctx
  OA["Operational Analytics"]:::ctx
  LEG["Legacy monolith"]:::ext
  CMS["Issuer card system"]:::ext
  SK(["Shared Kernel: transaction_id, card_hash, risk enums, audit event envelope"]):::sk

  RD -->|"Customer-Supplier"| TI
  RD -->|"Customer-Supplier"| FA
  RD -->|"Customer-Supplier"| RS
  CP -->|"Customer-Supplier: profile lookup"| TI
  TI -->|"Customer-Supplier: enriched transactions"| FA
  TI -->|"Customer-Supplier: enriched transactions"| CP
  TI -->|"Customer-Supplier: decision request"| RS
  FA -->|"Customer-Supplier: engine signals"| RS
  RS -->|"Customer-Supplier: alerts"| CM
  RS -->|"Conformist: follows Risk Scoring schema"| NT
  CM -->|"Customer-Supplier: notification requests"| NT
  RS -->|"Conformist"| OA
  CM -->|"Conformist"| OA
  FA -->|"Conformist"| OA
  LEG <-->|"Anti-corruption layer"| TI
  CM -->|"Anti-corruption layer"| CMS

  SK -.- TI
  SK -.- RS
  SK -.- CM
  SK -.- AU
```

All contexts publish audit events to Audit and Compliance through the shared kernel envelope. Edges are omitted to keep the diagram readable.
