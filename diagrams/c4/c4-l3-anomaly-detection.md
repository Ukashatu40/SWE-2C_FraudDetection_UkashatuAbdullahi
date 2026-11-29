# C4 Level 3: anomaly-detection

The inference runtime (in-process ONNX Runtime in Java or a separate Python service) is decided on Day 8 (ADR-001). Components below are runtime-neutral.

```mermaid
flowchart TB
  classDef comp fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff

  RISK["risk-scoring"]:::ext
  FSTORE["feature-store"]:::ext
  KAFKA["Kafka"]:::ext
  STORE[("Model registry and object storage")]:::store

  subgraph API["API handlers"]
    AG["AnomalyScoringGrpcService<br/>AnomalyDetectionService.Score"]
  end

  subgraph DOM["Domain service layer"]
    FA["FeatureAssembler<br/>vector build, missing-feature defaults"]
    MR["ModelRouter<br/>champion, traffic split, challenger shadow"]
    IE["InferenceEngine<br/>runtime decided Day 8"]
    EC["EnsembleCombiner<br/>supervised, unsupervised, sequence"]
    EP["ExplanationProvider<br/>top 5 contributions, method decided Day 8"]
    DM["DriftMonitor<br/>PSI hourly, KS test"]
    ML["ModelLoader and WarmUp"]
  end

  subgraph REPO["Repository layer"]
    MAS["ModelArtifactStore<br/>object storage access"]
  end

  subgraph ADP["Integration adapters"]
    FSC["FeatureStoreClient<br/>gRPC"]
    REG["ModelRegistryClient"]
    PUB["ScorePublisher<br/>fraud.ml.scores"]
    AUP["AuditEventPublisher"]
  end

  subgraph INF["Infrastructure"]
    HE["Health endpoint /healthz<br/>ready only after warm-up"]
    ME["Metrics exporter"]
    CL["Configuration loader"]
  end

  class AG,FA,MR,IE,EC,EP,DM,ML,MAS,FSC,REG,PUB,AUP comp
  class HE,ME,CL infra

  RISK --> AG
  AG --> FA
  FA --> FSC
  FA --> MR
  MR --> IE
  IE --> EC
  EC --> EP
  EP --> AG
  AG --> PUB
  AG --> DM

  FSC --> FSTORE
  ML --> MAS
  ML --> REG
  ML --> MR
  MAS --- STORE
  REG --- STORE
  PUB -.->|"fraud.ml.scores"| KAFKA
  AUP -.->|"fraud.audit.events"| KAFKA
  DM --> AUP
```

Notes:

- Readiness is reported only after models are loaded and warmed, so no request hits a cold model.
- Fallback when this service fails is rules-only scoring with a stricter threshold, applied by risk-scoring.
- Open: where top-5 feature contributions are computed without exceeding the inference budget.
