# C4 Level 3: graph-analysis

The service follows [ADR-012](../../docs/adr/ADR-012-ports-and-adapters.md): adapters around use cases. Design: [graph design](../../docs/08-graph/graph-design.md).

```mermaid
flowchart TB
  classDef comp fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff

  RISK["risk-scoring"]:::ext
  KAFKA["Kafka"]:::ext
  CLOCK["Scheduler"]:::ext
  NEO[("Neo4j")]:::store
  COLD[("Cold archive")]:::store

  subgraph IN["Incoming adapters"]
    GS["GraphAnalysisGrpcService<br/>AnalyseRelationships"]
    GC["GraphConsumer, three times<br/>transactions, identities, labels"]
    US["UpkeepSchedule"]
  end

  subgraph APP["Use cases"]
    AR["AnalyseRelationships<br/>two reads at the same time"]
    FL["FraudLabels<br/>what a closed case marks"]
    GU["GraphUpkeep<br/>communities, pruning, reconciliation"]
  end

  subgraph CORE["Core, plain Java"]
    SC["GraphScorer<br/>facts to a score and reasons"]
    CR["CommunityRules<br/>which groups are suspicious"]
    GP["GraphPolicy<br/>configs/graph/policy.yaml"]
  end

  subgraph OUT["Outgoing adapters"]
    NG["Neo4jGraph<br/>lookups and updates"]
    NM["Neo4jMaintenance<br/>Louvain, PageRank, pruning, repair"]
    FA["FileArchive"]
    MO["MicrometerGraphObserver"]
  end

  class GS,GC,US,AR,FL,GU,SC,CR,GP,NG,NM,FA comp
  class MO infra

  RISK --> GS
  KAFKA -.-> GC
  CLOCK --> US
  GS --> AR
  GC --> FL
  GC --> NG
  US --> GU
  AR --> SC
  AR --> NG
  GU --> CR
  GU --> NM
  GU --> FA
  SC --> GP
  CR --> GP
  AR --> MO
  GU --> MO
  NG --- NEO
  NM --- NEO
  FA --- COLD
```

Notes:

- The Cypher texts are files in `configs/graph`. Documents, tests and the service use the same ones.
- The consumers save the Kafka position in Neo4j, in the same transaction as the data.
- Signals are not published to fraud.graph.signals yet. They are part of the decision.
