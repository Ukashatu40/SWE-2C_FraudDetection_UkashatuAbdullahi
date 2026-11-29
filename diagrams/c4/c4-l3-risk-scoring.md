# C4 Level 3: risk-scoring

Orchestrates the decision path per ADR-004.

```mermaid
flowchart TB
  classDef comp fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff

  ING["transaction-ingestion"]:::ext
  GW["API Gateway"]:::ext
  RULES["rule-engine"]:::ext
  ANOM["anomaly-detection"]:::ext
  GRAPH["graph-analysis"]:::ext
  KAFKA["Kafka"]:::ext
  DB[("PostgreSQL")]:::store

  subgraph API["API handlers"]
    SG["RiskScoringGrpcService<br/>RiskScoringService.ComputeScore"]
    SC["RiskScoreController<br/>REST GET /api/v1/transactions/{id}/risk-score"]
  end

  subgraph DOM["Domain service layer"]
    SO["SignalOrchestrator<br/>parallel fan-out, per-call deadlines"]
    FP["FallbackPolicy<br/>degradation rules"]
    AG["ScoreAggregator<br/>weighted linear, maximum, Bayesian"]
    TH["ThresholdResolver<br/>market, channel, card product"]
    DM["DecisionMaker<br/>band to action"]
    EB["ExplanationBuilder<br/>rules, top 5 features, graph, weights, versions"]
    DR["DecisionRecorder"]
  end

  subgraph REPO["Repository layer"]
    DRP["DecisionRepository"]
    CR["ConfigRepository<br/>thresholds and weights"]
    OB["OutboxRepository"]
  end

  subgraph ADP["Integration adapters"]
    RC["RuleEngineClient<br/>gRPC"]
    AC["AnomalyClient<br/>gRPC"]
    GC["GraphClient<br/>gRPC"]
    PUB["DecisionPublisher<br/>fraud.decisions, fraud.alerts"]
    RDC["ReferenceDataConsumer"]
    CC["ConfigCache"]
  end

  subgraph INF["Infrastructure"]
    HE["Health endpoint /healthz"]
    ME["Metrics exporter<br/>decision_degraded_total"]
    CL["Configuration loader"]
  end

  class SG,SC,SO,FP,AG,TH,DM,EB,DR,DRP,CR,OB,RC,AC,GC,PUB,RDC,CC comp
  class HE,ME,CL infra

  ING --> SG
  GW --> SC
  SG --> TH
  SG --> SO
  SO --> RC
  SO --> AC
  SO --> GC
  SO --> FP
  FP --> AG
  SO --> AG
  AG --> DM
  TH --> DM
  DM --> EB
  EB --> DR
  DR --> DRP
  SC --> DRP

  RC --> RULES
  AC --> ANOM
  GC --> GRAPH
  CR --> CC
  TH --> CC
  DRP --- DB
  CR --- DB
  OB --- DB
  DR --> OB
  OB --> PUB
  PUB -.->|"fraud.decisions, fraud.alerts, fraud.audit.events"| KAFKA
  KAFKA -.->|"fraud.reference.updates"| RDC
  RDC --> CC
```

Notes:

- SignalOrchestrator enforces deadlines (rules 30 ms, ML 25 ms, graph 35 ms). FallbackPolicy decides what a missing signal means: rules-only with a stricter threshold, or a score margin.
- Decisions and the outbox row are written in one local transaction before the response. Failure means a retryable error, not an unrecorded decision.
- The decision record includes model and rule versions and the correlation identifier.
