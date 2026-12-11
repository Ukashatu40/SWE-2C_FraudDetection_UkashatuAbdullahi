# C4 Level 2: Container diagram (final for Day 3)

Solid arrows are synchronous calls, labelled with the RPC or REST route. Dashed arrows are Kafka events, labelled with topics. Topic names are provisional until Day 4. Every service also publishes fraud.audit.events.

```mermaid
flowchart TB
  classDef svc fill:#1168bd,stroke:#0b4884,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef ui fill:#5c6bc0,stroke:#283593,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff

  NET["Card payment networks"]:::ext
  TPE["Third-party enrichment"]:::ext
  CBS["Core banking system"]:::ext
  CMS["Issuer card management system"]:::ext
  MSG["Messaging providers"]:::ext
  REG["Regulatory reporting systems"]:::ext
  LEG["Legacy monolith"]:::ext
  CBK["Chargeback systems"]:::ext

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
  REDIS[("Redis A<br/>online features")]:::store
  PGFS[("PostgreSQL<br/>offline features")]:::store
  PGCP[("PostgreSQL<br/>profiles")]:::store
  PGRD[("PostgreSQL<br/>reference data")]:::store
  PGCM[("PostgreSQL<br/>cases, saga state")]:::store
  PGNT[("PostgreSQL<br/>templates, deliveries")]:::store
  PGAU[("Append-only store<br/>hash-chained audit")]:::store
  TSDB[("TimescaleDB<br/>read models")]:::store
  REDISB[("Redis B<br/>rate limits, response cache")]:::store

  NET -->|"authorisation request, sync"| GW
  CMUI --> GW
  DASH --> GW
  RMC --> GW
  GW --- REDISB

  GW -->|"TransactionIngestionService.SubmitTransaction"| TI
  GW -->|"DecisionQueryService.GetRiskScore"| RS
  GW -->|"RuleManagementService.ListRules, CreateRule"| RE
  GW -->|"CaseService.ListCases, DecideCase"| CM
  GW -->|"DashboardService.GetDashboardMetrics"| AN
  GW -->|"audit query service, designed Day 6"| AU

  TI -->|"CustomerProfileService.GetProfile"| CP
  TI -->|"RiskScoringService.ComputeScore"| RS
  RS -->|"RuleEngineService.Evaluate"| RE
  RS -->|"AnomalyDetectionService.Score"| AD
  RS -->|"GraphAnalysisService.AnalyseRelationships"| GA
  RE -->|"FeatureStoreService.GetFeatures"| FS
  CM ---|"CustomerProfileService.UpdateProfile"| CP
  TI ---|"ReferenceDataService.GetSnapshot"| RD
  RE ---|"ReferenceDataService.GetSnapshot"| RD
  RS ---|"ReferenceDataService.GetSnapshot"| RD
  AD -->|"FeatureStoreService.GetFeatures"| FS

  TI -->|"HTTPS device-risk lookup"| TPE
  LEG <-->|"anti-corruption layer"| TI
  CM -->|"REST freeze, unfreeze, block, reissue"| CMS
  CM -->|"REST account status and balance"| CBS
  CM <-->|"chargeback adapter"| CBK
  NT -->|"HTTPS delivery"| MSG
  AU -->|"scheduled reports"| REG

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

  TI -.->|"publishes fraud.transactions.raw, fraud.transactions.enriched"| KAFKA
  RE -.->|"publishes fraud.rules.evaluations"| KAFKA
  AD -.->|"publishes fraud.ml.scores"| KAFKA
  GA -.->|"publishes fraud.graph.signals"| KAFKA
  RS -.->|"publishes fraud.decisions, fraud.alerts, fraud.notifications"| KAFKA
  CP -.->|"publishes fraud.profiles.updates"| KAFKA
  RD -.->|"publishes fraud.reference.updates"| KAFKA
  CM -.->|"publishes fraud.cases.events, fraud.notifications"| KAFKA
  NT -.->|"publishes fraud.notifications.status"| KAFKA
  SVC -.->|"every service publishes fraud.audit.events"| KAFKA

  KAFKA -.->|"fraud.reference.updates"| TI
  KAFKA -.->|"fraud.reference.updates, fraud.transactions.enriched"| RE
  KAFKA -.->|"fraud.transactions.enriched, fraud.cases.events"| GA
  KAFKA -.->|"fraud.transactions.enriched, fraud.profiles.updates"| FS
  KAFKA -.->|"fraud.decisions, fraud.cases.events"| CP
  KAFKA -.->|"fraud.reference.updates"| RS
  KAFKA -.->|"fraud.alerts, fraud.notifications.status"| CM
  KAFKA -.->|"fraud.notifications"| NT
  KAFKA -.->|"fraud.audit.events"| AU
  KAFKA -.->|"fraud.decisions, fraud.transactions.enriched, fraud.alerts, fraud.rules.evaluations, fraud.ml.scores, fraud.cases.events"| AN

  MESH -.-|"sidecar on every service"| SVC
  OBS -.-|"metrics, logs, traces"| SVC
  VAULT -.-|"secrets and keys"| SVC
```

## Provisional topics (confirmed on Day 4)

| Topic                       | Maps to name in the brief | Producer              | Consumers                                           |
| --------------------------- | ------------------------- | --------------------- | --------------------------------------------------- |
| fraud.transactions.raw      | transactions.raw (p.6)    | transaction-ingestion | none yet (replay and audit)                         |
| fraud.transactions.enriched | transactions.enriched     | transaction-ingestion | graph-analysis, feature-store, rule-engine (shadow) |
| fraud.decisions             | fraud.decisions           | risk-scoring          | customer-profile, analytics                         |
| fraud.alerts                | fraud.alerts              | risk-scoring          | case-management                                     |
| fraud.rules.evaluations     | new                       | rule-engine           | analytics                                           |
| fraud.ml.scores             | new                       | anomaly-detection     | analytics                                           |
| fraud.cases.events          | new                       | case-management       | customer-profile, graph-analysis, analytics         |
| fraud.notifications         | notifications.outbound    | case-management       | notification                                        |
| fraud.notifications.status  | new                       | notification          | none yet                                            |
| fraud.profiles.updates      | new                       | customer-profile      | feature-store                                       |
| fraud.reference.updates     | new                       | reference-data        | ingestion, rule-engine, risk-scoring                |
| fraud.audit.events          | audit.events              | every service         | audit-compliance                                    |

`graph.updates` (p.7) is not used. graph-analysis consumes fraud.transactions.enriched directly (p.34).
