# Fraud graph: synchronisation

```mermaid
flowchart LR
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff
  classDef topic fill:#6b21a8,stroke:#4c1d95,color:#fff
  classDef job fill:#b45309,stroke:#7c2d12,color:#fff

  T1(["fraud.transactions.enriched"]):::topic
  T2(["fraud.profiles.updates"]):::topic
  T3(["fraud.cases.events"]):::topic
  DLQ(["fraud.dlq.graph-analysis"]):::topic

  subgraph GA["graph-analysis"]
    C1["graph-updater<br/>batches of up to 500"]
    C2["identity-updater"]
    C3["label-updater"]
    L["AnalyseRelationships<br/>lookup and patterns in parallel"]
    N["Communities and centrality<br/>nightly"]:::job
    R["Reconciliation<br/>daily"]:::job
    P["Pruning<br/>daily, over 180 days"]:::job
  end

  W[("Neo4j primary<br/>data and Kafka position<br/>in one transaction")]:::store
  Q[("Neo4j read replica")]:::store
  LED[("transaction-ingestion<br/>ledger")]:::store
  COLD[("Cold archive<br/>object storage")]:::store
  RS["risk-scoring"]

  T1 --> C1
  T2 --> C2
  T3 --> C3
  C1 & C2 & C3 --> W
  C1 -.->|"unreadable or refused"| DLQ
  RS -->|"35 ms deadline"| L
  L --> W
  W -.->|"asynchronous copy"| Q
  Q --> N
  N -->|"small result"| W
  LED --> R
  R -->|"adds what is missing"| W
  W --> P
  P -->|"first"| COLD
  P -->|"then delete"| W
```

Built and tested in samples/platform: the three consumers, the lookup, the nightly analysis, pruning with a file archive, and the repair of missing transactions. Not built: the replica (Enterprise Edition), the read API of the ledger, and the object storage.
