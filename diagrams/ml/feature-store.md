# Feature store data flow

```mermaid
flowchart LR
  subgraph RT["Real-time tier, during the decision"]
    RE["rule-engine"] -->|"GetFeatures with the transaction"| FS["feature-store"]
    AD["anomaly-detection"] -->|"GetFeatures with the transaction"| FS
    FS -->|"one script per entity:<br/>record, then read"| R[("Redis<br/>windows, 10 min to 24 h")]
  end
  subgraph REPAIR["Repair path"]
    K(["Kafka<br/>fraud.transactions.enriched"]) --> C["Consumer PO-FEATURES<br/>adds what is missing"]
    C --> R
  end
  subgraph BATCH["Batch tier, daily"]
    H[("History")] --> SP["Spark job, 22:00 UTC"]
    SP --> PG[("PostgreSQL<br/>values per card and day")]
    PG --> Q{"Plausible?"}
    Q -->|"midnight"| RB[("Redis<br/>batch features, 25 h")]
    Q -->|"no"| AL["Alert, keep the old values"]
  end
  FS --> RB
  PG -.->|"joined by date"| TD["Training data"]
```

Built in samples/platform: the real-time tier and the reading of batch features. The repair path and the batch job are specified only.
