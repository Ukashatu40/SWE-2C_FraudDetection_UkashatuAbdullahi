# C4 Level 3: transaction-ingestion

Layers follow p.29: API handlers, domain service layer, repository layer, integration adapters, infrastructure.

```mermaid
flowchart TB
  classDef comp fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff

  GW["API Gateway"]:::ext
  PROFILE["customer-profile"]:::ext
  RISK["risk-scoring"]:::ext
  DEVAPI["Third-party device-risk API"]:::ext
  LEGACY["Legacy monolith"]:::ext
  KAFKA["Kafka"]:::ext
  DB[("PostgreSQL")]:::store

  subgraph API["API handlers"]
    TC["TransactionGrpcService<br/>SubmitTransaction, called by the gateway"]
    CA["Channel adapters<br/>POS, e-commerce, mobile wallet, ATM, UPI"]
  end

  subgraph DOM["Domain service layer"]
    VAL["TransactionValidator"]
    NRM["Protection<br/>hashes card, address, device, IP"]
    IDEM["IdempotencyService"]
    ENR["EnrichmentOrchestrator<br/>parallel, 15 ms deadlines"]
    DEC["DecisionCoordinator"]
  end

  subgraph REPO["Repository layer"]
    TR["TransactionRepository"]
    OB["OutboxRepository"]
  end

  subgraph ADP["Integration adapters"]
    PC["ProfileClient<br/>gRPC"]
    DR["DeviceRiskClient<br/>HTTPS, circuit breaker"]
    GEO["IpGeoLookup<br/>in-process database"]
    RC["RiskScoringClient<br/>gRPC"]
    REL["OutboxRelay<br/>Kafka producer"]
    RDC["ReferenceDataConsumer"]
    ACL["LegacyAdapter<br/>anti-corruption layer"]
  end

  subgraph INF["Infrastructure"]
    HE["Health endpoint /healthz"]
    ME["Metrics exporter"]
    CL["Configuration loader"]
    TRC["Trace context propagation"]
  end

  class TC,CA,VAL,NRM,IDEM,ENR,DEC,TR,OB,PC,DR,GEO,RC,REL,RDC,ACL comp
  class HE,ME,CL,TRC infra

  GW --> TC
  TC --> CA
  CA --> VAL
  LEGACY <--> ACL
  ACL --> NRM
  VAL --> NRM
  NRM --> IDEM
  IDEM -->|"1 store the arrival"| TR
  IDEM --> ENR
  ENR --> PC
  ENR --> DR
  ENR --> GEO
  ENR --> DEC
  DEC --> RC
  DEC -->|"2 store the decision"| TR

  PC --> PROFILE
  DR --> DEVAPI
  RC --> RISK
  TR --- DB
  OB --- DB
  TR --> OB
  OB --> REL
  REL -.->|"fraud.transactions.raw, fraud.transactions.enriched"| KAFKA
  KAFKA -.->|"fraud.reference.updates"| RDC
  RDC --> ENR
```

Notes:

- The arrival is stored before the enrichment, because the name of the card comes from this database (since Day 10). The lookups then run in parallel with a deadline of 15 ms.
- The card number ends in Protection ([ADR-018](../../docs/adr/ADR-018-card-data-boundary.md)).
- Fallbacks: default profile, no device signal. Both writes fail closed.
- Built: all except the channel adapters, the legacy adapter, the reference data consumer, the device-risk client and the location lookup.
- The outbox relay publishes only after the local transaction commits.
