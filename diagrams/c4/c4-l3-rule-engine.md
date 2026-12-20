# C4 Level 3: rule-engine

Core components come from p.6: Rule Parser, Condition Evaluator, Temporal Aggregator, Action Executor, Rule Cache, Rule Management API. Others support lifecycle, shadow mode and simulation (p.9, p.32).

```mermaid
flowchart TB
  classDef comp fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  classDef infra fill:#6d4c41,stroke:#3e2723,color:#fff
  classDef store fill:#2e7d32,stroke:#1b5e20,color:#fff

  RISK["risk-scoring"]:::ext
  RMC["Rule Management Console via gateway"]:::ext
  FSTORE["feature-store"]:::ext
  KAFKA["Kafka"]:::ext
  DB[("PostgreSQL")]:::store
  ARC[("Object storage<br/>enriched history, 120 days")]:::store

  subgraph API["API handlers"]
    EG["RuleEvaluationGrpcService<br/>RuleEngineService.Evaluate"]
    RM["RuleManagementGrpcService<br/>ListRules, CreateRule"]
  end

  subgraph DOM["Domain service layer"]
    RP["RuleParser<br/>YAML or JSON, JSON Schema validation"]
    CE["ConditionEvaluator<br/>AND, OR, NOT, 10 operators"]
    TA["TemporalAggregator<br/>windowed count, sum, avg, max, min"]
    AE["ActionExecutor<br/>flag, block, score_adjust, notify, step_up_auth"]
    RCH["RuleCache<br/>compiled rules, atomic rule-set swap"]
    LC["RuleLifecycleService<br/>draft to retired, approvals"]
    VS["RuleVersionService<br/>versions, rollback"]
    SH["ShadowEvaluator"]
    SIM["SimulationService<br/>30-day backtest"]
    ACT["RuleSetActivator<br/>blue-green switch"]
  end

  subgraph REPO["Repository layer"]
    RR["RuleRepository"]
    SR["RuleStatsRepository"]
    OB["OutboxRepository"]
  end

  subgraph ADP["Integration adapters"]
    FSC["FeatureStoreClient<br/>gRPC"]
    RDC["ReferenceDataConsumer"]
    TEC["TransactionEnrichedConsumer<br/>shadow input, history archive"]
    EVP["EvaluationPublisher<br/>fraud.rules.evaluations"]
    AUP["AuditEventPublisher"]
  end

  subgraph INF["Infrastructure"]
    HE["Health endpoint /healthz"]
    ME["Metrics exporter"]
    CL["Configuration loader"]
  end

  class EG,RM,RP,CE,TA,AE,RCH,LC,VS,SH,SIM,ACT,RR,SR,OB,FSC,RDC,TEC,EVP,AUP comp
  class HE,ME,CL infra

  RISK --> EG
  RMC --> RM
  EG --> RCH
  RCH --> CE
  CE --> TA
  TA --> FSC
  CE --> AE
  AE --> EG
  RM --> LC
  LC --> VS
  VS --> RR
  LC --> RP
  RP --> ACT
  ACT --> RCH
  SH --> CE
  TEC --> SH
  SIM --> CE
  TEC --> ARC
  ARC --> SIM
  CE --> SR

  FSC --> FSTORE
  RR --- DB
  SR --- DB
  OB --- DB
  SR --> OB
  LC --> AUP
  AUP --> OB
  OB --> EVP
  EVP -.->|"fraud.rules.evaluations, fraud.audit.events"| KAFKA
  KAFKA -.->|"fraud.reference.updates"| RDC
  KAFKA -.->|"fraud.transactions.enriched, fraud.cases.events"| TEC
```

Notes:

- The rule set is replaced atomically (blue-green, p.17): either all rules of a version apply or none.
- Windowed counters belong to feature-store and are recorded during the read ([ADR-010](../../docs/adr/ADR-010-velocity-counters-at-decision-time.md)).
- SimulationService replays an archive of enriched transactions that this service writes to object storage ([simulation](../../docs/06-rules/simulation.md)).
- API handlers are the incoming adapters, repositories and integration adapters the outgoing ones ([ADR-012](../../docs/adr/ADR-012-ports-and-adapters.md)).
