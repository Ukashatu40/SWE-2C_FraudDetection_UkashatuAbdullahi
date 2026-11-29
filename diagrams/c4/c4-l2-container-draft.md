# C4 Level 2: Container diagram (draft)

Draft. Day 3 finalises it: Kafka topic names on dashed arrows and the full set of RPC arrows. Synchronous calls shown here are tentative.

```mermaid
flowchart TB
  classDef svc fill:#1168bd,stroke:#0b4884,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef ui fill:#5c6bc0,stroke:#283593,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff

  EXT["External systems, see C4 Level 1"]:::ext

  subgraph FE["Front-end applications"]
    CMUI["Case Management Web UI"]:::ui
    DASH["Analytics Dashboard"]:::ui
    RMC["Rule Management Console"]:::ui
  end

  GW["API Gateway<br/>Kong"]:::infra
  KAFKA["Apache Kafka and Schema Registry"]:::infra
  MESH["Istio and Envoy sidecars"]:::infra
  OBS["Prometheus, Grafana, Jaeger, ELK or EFK"]:::infra
  VAULT["HashiCorp Vault"]:::infra

  subgraph SVC["Microservices, Java and Spring Boot"]
    TI["transaction-ingestion"]:::svc
    RE["rule-engine"]:::svc
    AD["anomaly-detection"]:::svc
    GA["graph-analysis"]:::svc
    RS["risk-scoring"]:::svc
    FS["feature-store"]:::svc
    CP["customer-profile"]:::svc
    RD["reference-data"]:::svc
    CM["case-management"]:::svc
    NT["notification"]:::svc
    AU["audit-compliance"]:::svc
    AN["analytics"]:::svc
  end

  PGTI[("PostgreSQL<br/>transactions, outbox")]:::store
  PGRE[("PostgreSQL<br/>rules, versions")]:::store
  MLF[("Model registry and object storage")]:::store
  NEO[("Neo4j<br/>fraud graph")]:::store
  PGRS[("PostgreSQL<br/>thresholds, decisions")]:::store
  REDIS[("Redis<br/>online features")]:::store
  PGFS[("PostgreSQL<br/>offline features")]:::store
  PGCP[("PostgreSQL<br/>profiles")]:::store
  PGRD[("PostgreSQL<br/>reference data")]:::store
  PGCM[("PostgreSQL<br/>cases, saga state")]:::store
  PGNT[("PostgreSQL<br/>templates, deliveries")]:::store
  PGAU[("Append-only store<br/>hash-chained audit")]:::store
  TSDB[("TimescaleDB<br/>read models")]:::store

  EXT --> GW
  CMUI --> GW
  DASH --> GW
  RMC --> GW
  GW --> TI & RS & RE & CM & AN & AU

  TI ---|"GetProfile"| CP
  TI ---|"ComputeScore"| RS
  RS ---|"Evaluate"| RE
  RS ---|"Score"| AD
  RS ---|"AnalyseRelationships"| GA
  RE ---|"GetFeatures"| FS
  AD ---|"GetFeatures"| FS

  TI --- PGTI
  RE --- PGRE
  AD --- MLF
  GA --- NEO
  RS --- PGRS
  FS --- REDIS
  FS --- PGFS
  CP --- PGCP
  RD --- PGRD
  CM --- PGCM
  NT --- PGNT
  AU --- PGAU
  AN --- TSDB

  SVC <-.->|"domain events, async, topics fixed Day 4"| KAFKA
  MESH -.-|"sidecar on every service"| SVC
  OBS -.-|"metrics, logs, traces"| SVC
  VAULT -.-|"secrets and keys"| SVC
```
