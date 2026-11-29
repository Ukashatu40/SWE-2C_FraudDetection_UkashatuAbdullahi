# Requirements Traceability Matrix v0.1

Source: brief 463549C (43 pages). Page numbers are the footer page numbers. Status values: Not started, In progress, Drafted, Validated.
Every row is mandatory unless Class is OPT. Rows tagged [ENH] are enhancements, not brief requirements.

Class codes: ARCH architectural, TECH technical, RES research and analysis, SEC security and compliance, SIM simulation and case study, SUB presentation and submission, OPT optional.

Review status: unreviewed by owner. Spot-check against the PDF before relying on it.

## Submission and process

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| SUB-01 | SUB | Commit daily by 11:59 PM IST; late commit costs 2% of that day's deliverables | p.27 | 15 dated commits | repo history | git log timestamps vs IST cutoff | Not started |
| SUB-02 | SUB | Repo name SWE-2C_FraudDetection_[YourFullName] | p.40 | Repository | root | name check | Not started |
| SUB-03 | SUB | Top-level paths /docs /diagrams /api-specs /configs /samples /presentation /daily-commits and README.md | p.40 | Folder structure | root | tree check in CI | Drafted |
| SUB-04 | SUB | Conventional Commits; no trivial commits | p.40 | Commit messages | git history | commitlint | Not started |
| SUB-05 | SUB | Commit tag per day (Day01_Domain_Immersion ... Day15_Final_Assembly) | p.38 | 15 tagged commits | git history | tags vs table in p.38 | Not started |
| SUB-06 | SUB | Daily log: work done, decisions, blockers | pp.28, 40 | One log per day | daily-commits/ | 15 files exist | Not started |
| SUB-07 | SUB | File naming ProjectCode_YourName_DeliverableName | p.37 | Submission files | submission bundle | filename check | Not started |
| SUB-08 | SUB | Consolidate Days 1-15 into one or two PDFs and/or one xlsx, sections labelled by day and topic; PDFs readable and unprotected | p.37 | Consolidated PDFs/xlsx | submission bundle | open each file, check labels | Not started |
| SUB-09 | SUB | README with clear navigation | pp.36, 40 | README.md | root | every link resolves | Drafted |
| SUB-10 | SUB | Transfer repo ownership to ZethetaIntern | pp.36-37 | Transfer | GitHub | confirmation | Not started |
| SUB-11 | SUB | Acknowledge AI use in footnote or /docs/AI_USAGE.md; substantial modification; ability to explain decisions | p.41 | AI_USAGE.md | docs/AI_USAGE.md | owner can explain each ADR unaided | Drafted |
| SUB-12 | OPT | Video walkthrough (bonus) | p.36 | Video | presentation/ | plays | Not started |

## Part A domain requirements (apply across days)

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| A-01 | ARCH | 8-12 independently deployable microservices, each owning a bounded context and its data | pp.3-5, 28 | Service set | docs/03-architecture/ | no shared DBs; no circular dependencies | Not started |
| A-02 | ARCH | Contexts talk through APIs or events, never shared databases; ACL toward legacy | p.5 | Context rules | docs/03-architecture/bounded-contexts.md | dependency graph check | Not started |
| A-03 | ARCH | Strangler Fig migration with anti-corruption layer | pp.4-5 | Migration plan | docs/03-architecture/migration.md | review | Not started |
| A-04 | TECH | Critical path (ingestion to risk decision) over gRPC within 100 ms p99 combined; SLA per service and per hop | p.6 | Latency budget | docs/03-architecture/latency-budget.md | arithmetic reconciles with p.15 and p.12 targets | Not started |
| A-05 | TECH | External REST via gateway; OpenAPI 3.0; versioned paths; consistent error format | p.6 | OpenAPI spec | api-specs/openapi/ | spec lint | Not started |
| A-06 | TECH | Kafka backbone; topics named in pp.6-7; partition by card_number_hash for per-card ordering | pp.6-7 | Topic design | docs/04-events/kafka-topology.md | topic list matches Day 4 table | Not started |
| A-07 | ARCH | Sagas: orchestration for complex fraud workflows, choreography for simple pipelines | p.7 | Saga design | docs/04-events/sagas.md | compensation per step | Not started |
| A-08 | ARCH | CQRS: write side strongly consistent; read side materialised via Kafka Streams or ksqlDB from fraud.decisions | p.7 | Read models | docs/04-events/cqrs.md | one topology per view | Not started |
| A-09 | OPT | Event sourcing optional; natural fit for Audit | p.7 | Decision note | docs/adr/ | ADR | Not started |
| A-10 | ARCH | Document which operations are strongly vs eventually consistent, with maximum staleness for the latter | pp.7-8 | Consistency register | docs/04-events/consistency-register.md | every async path has a stated staleness bound | Not started |
| A-11 | TECH | Rule engine capabilities: authoring without code, versioning, priority with short-circuit, chaining, simulation, A/B shadow, performance monitoring | p.9 | Rule engine design | docs/06-rules/ | covered in Day 7 rows | Not started |
| A-12 | TECH | ML: supervised and unsupervised model families considered; feature categories (transaction, cardholder, velocity, distance, device, derived) | p.10 | ML design | docs/07-ml/ | feature list covers all six categories | Not started |
| A-13 | TECH | Serving: sub-10 ms inference; A/B traffic split; warm-up; feature store integration; PSI and KS monitoring; ensemble | pp.10-11 | Serving architecture | docs/07-ml/serving.md | latency claim labelled TARGET or MEASURED | Not started |
| A-14 | TECH | Graph: Neo4j recommended, choice justified vs Neptune and JanusGraph; relationship types transacted_with, shared_device, shared_address, shared_phone, same_beneficiary, linked_via_transaction | p.11 | Graph design | docs/08-graph/ | justification table | Not started |
| A-15 | TECH | Risk score 0-1000; three aggregation strategies (weighted linear, max, Bayesian); weights per channel and market | p.12 | Scoring design | docs/09-risk-scoring/ | worked example per strategy | Not started |
| A-16 | TECH | Thresholds configurable per market, channel and card product; bands 0-199 approve (<100 ms), 200-599 step-up (<5 s), 600-799 review (<4 h), 800-1000 decline (<100 ms) | p.12 | Threshold config model | docs/09-risk-scoring/ | config schema | Not started |
| A-17 | SEC | Explainability: triggered rules (id, name, values), top 5 ML features (SHAP or LIME), suspicious graph relationships, engine weights; stored in Audit and retrievable | pp.12-13 | Decision explanation contract | docs/09-risk-scoring/explainability.md | sample decision record | Not started |
| A-18 | SEC | Comply with PCI DSS, RBI and GDPR simultaneously with jurisdiction-based configuration | p.13 | Compliance design | docs/10-security/compliance.md | requirement-to-component map | Not started |
| A-19 | SEC | Service mesh: mTLS, traffic management, observability | p.14 | Mesh design | configs/istio/ | istioctl analyze | Not started |
| A-20 | SEC | Gateway: JWT RS256, OAuth2 client credentials, API keys, RBAC, rate limits, REST-to-gRPC transcoding, 5 s risk-score cache, TLS 1.3, schema validation, logging | p.14 | Gateway design | docs/05-apis/gateway.md | feature checklist | Not started |
| A-21 | TECH | Observability: Prometheus, Grafana, structured logs, tracing with trace context across gRPC and Kafka; correlation ID per transaction | p.15 | Observability design | docs/12-observability/ | trace propagation shown for both transports | Not started |
| A-22 | TECH | SLA targets: p50 <50 ms, p95 <150 ms, p99 <200 ms pipeline; detection >95%; false positive <0.5%; availability 99.99% critical and 99.9% non-critical; consumer lag <1000/partition; 5xx <0.1%; model p99 <10 ms; graph p99 <50 ms | p.15 | SLA document | docs/12-observability/sla.md | conflicts with p.6 and p.12 resolved explicitly | Not started |
| A-23 | TECH | Alerting P1-P4 with escalation; runbooks for every P1 and P2 | p.15 | Alert rules and runbooks | configs/prometheus/, docs/12-observability/runbooks/ | promtool check | Not started |
| A-24 | TECH | Containers: multi-stage, distroless or Alpine, under 100 MB, USER 1000, /healthz, EXPOSE, LABELs (version, commit, build date) | p.16 | Dockerfiles | samples/ | image size measured | Not started |
| A-25 | TECH | Kubernetes: namespaces per environment, requests and limits, Deployment rollout settings, Services, ConfigMaps, Secrets via Vault and external-secrets, HPA (incl. consumer lag), PDB, NetworkPolicy | p.16 | Manifests | samples/ | kubeconform | Not started |
| A-26 | TECH | Deployment per service: canary ML, blue-green rules, rolling ingestion with zero message loss, expand-contract for schema | p.17 | Deployment strategy | docs/11-infrastructure/deployment.md | per-service table | Not started |
| A-27 | ARCH | DR tiers: Tier 1 RPO <1 min RTO <5 min; Tier 2 RPO <15 min RTO <30 min; Tier 3 RPO <1 h RTO <4 h; Mumbai primary, Singapore secondary; MirrorMaker 2; DNS failover | p.17 | DR plan | docs/13-dr/ | tier assignment covers every service | Not started |
| A-28 | ARCH | Chaos strategy: at least 5 experiments with expected behaviour, validation criteria, detecting dashboards | p.17 | Experiment catalogue | docs/13-dr/chaos.md | 5+ entries complete | Not started |

## Days 1-3: decomposition (Level 1, 150 points)

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| D01-01 | TECH | Domain glossary, 50+ fraud terms with definitions | pp.27-28 | glossary.md | docs/01-domain/glossary.md | count >= 50 | Not started |
| D01-02 | RES | Legacy monolith analysis: functional areas mapped to business capabilities, external integrations, pain points | pp.27-28 | monolith-analysis.md | docs/01-domain/monolith-analysis.md | every B1.1 fact addressed | Not started |
| D01-03 | ARCH | External integrations documented (card networks, core banking, mobile app, regulatory endpoints) | p.27 | Integration table | docs/01-domain/monolith-analysis.md | matches C4 L1 | Not started |
| D01-04 | ARCH | Initial Event Storming (events, commands, aggregates) as Miro, Excalidraw or Draw.io export | pp.27-28 | Diagram export | diagrams/event-storming/ | event list consistent with Day 6 | Not started |
| D02-01 | ARCH | Bounded contexts documented: name, responsibilities, owned data, exposed API, consumed events | pp.4-5, 28 | Bounded Context Map | docs/03-architecture/bounded-contexts.md | 8 contexts from p.4-5 covered | Not started |
| D02-02 | ARCH | Service granularity 8-12 using six heuristics (capability, data ownership, team of 3-5, change frequency, scaling profile, failure isolation) | p.28 | Decomposition rationale | docs/03-architecture/service-decomposition.md | each service justified against heuristics | Not started |
| D02-03 | ARCH | Context map with relationship patterns (customer-supplier, conformist, ACL, shared kernel) | p.5 | DDD context map | diagrams/ddd/ | all contexts shown | Not started |
| D02-04 | ARCH | C4 Level 1 with protocol, direction and integration pattern per external system | pp.5, 28 | L1 diagram SVG/PNG plus source | diagrams/c4/ | render check; matches monolith analysis | Not started |
| D02-05 | ARCH | Service decomposition table: name, context, responsibility, language/framework, data store, owning team | p.28 | Table | docs/03-architecture/service-decomposition.md | registry cross-check | Not started |
| D02-06 | ARCH | Draft C4 Level 2 | p.28 | Draft diagram | diagrams/c4/ | render | Not started |
| D03-01 | ARCH | Final C4 L2: gRPC solid arrows with RPC names, Kafka dashed with topic names; DBs, broker, gateway, mesh sidecars, monitoring, front-ends | pp.5-6, 29 | L2 diagram | diagrams/c4/ | every arrow appears in contracts | Not started |
| D03-02 | ARCH | C4 L3 for Transaction Ingestion, Rule Engine, Anomaly Detection, Risk Scoring (handlers, domain layer, repository, adapters, health, metrics, config) | pp.6, 29 | 4 L3 diagrams | diagrams/c4/ | component names match code or specs | Not started |
| D03-03 | TECH | SLA table per service: p50/p95/p99, availability, TPS, error budget policy, dependency SLAs | p.29 | sla.md | docs/03-architecture/sla.md | per-hop figures sum correctly | Not started |
| D03-04 | ARCH | Polyglot persistence justification (PostgreSQL, Redis, Neo4j, TimescaleDB or Cassandra, Elasticsearch) | p.29 | persistence.md | docs/03-architecture/persistence.md | each store tied to a service | Not started |
| D03-05 | OPT | C4 Level 4 for Rule Engine (encouraged) | p.5 | L4 diagram | diagrams/c4/ | render | Not started |

## Days 4-6: communication (Level 2, 200 points)

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| D04-01 | TECH | At least 8 topics covering the lifecycle; per topic: name (domain.entity.action), partitions (calculated), replication (3 prod, 1 dev), retention, key, consumer groups | p.30 | Topic topology | docs/04-events/kafka-topology.md, configs/kafka/ | partition math shown | Not started |
| D04-02 | TECH | Schemas: TransactionEvent, EnrichedTransactionEvent, RuleEvaluationResult, AnomalyScore, GraphSignals, RiskDecision, CaseEvent, NotificationRequest, AuditEvent | p.30 | Avro or Protobuf files | api-specs/events/ | buf lint; compile | Not started |
| D04-03 | TECH | Schema versioning, Schema Registry config, BACKWARD (FULL for audit) | p.30 | Registry config | configs/kafka/ | compatibility check | Not started |
| D04-04 | TECH | DLQ topology for poison messages after N retries | p.30 | dlq.md | docs/04-events/dlq.md | per-topic DLQ listed | Not started |
| D05-01 | TECH | OpenAPI 3.0 for all external APIs; each endpoint: schemas, 2xx/4xx/5xx, auth, rate limit, examples | pp.30-31 | openapi.yaml | api-specs/openapi/ | swagger/spectral lint | Not started |
| D05-02 | TECH | Minimum endpoints: POST /api/v1/transactions; GET /api/v1/transactions/{id}/risk-score; GET /api/v1/cases; PUT /api/v1/cases/{id}/decision; GET and POST /api/v1/rules; GET /api/v1/dashboard/metrics | p.31 | Paths in spec | api-specs/openapi/ | path checklist | Not started |
| D05-03 | TECH | Protobuf services: RuleEngineService.Evaluate, AnomalyDetectionService.Score, GraphAnalysisService.AnalyseRelationships, RiskScoringService.ComputeScore, CustomerProfileService.GetProfile/UpdateProfile, FeatureStoreService.GetFeatures | p.31 | .proto files | api-specs/protobuf/ | buf lint | Not started |
| D05-04 | TECH | Per RPC: messages, deadline, retry policy, gRPC status codes | p.31 | Annotated protos or table | api-specs/protobuf/ | every RPC has all three | Not started |
| D05-05 | TECH | Gateway routing table (REST to gRPC) with transformation rules | p.31 | Routing config | configs/gateway/ | every REST path maps to a service | Not started |
| D05-06 | SEC | AuthN/AuthZ scheme documentation | p.31 | auth.md | docs/05-apis/auth.md | flows match Day 11 | Not started |
| D06-01 | ARCH | Event Storming: 50+ events, commands, aggregates, policies, read models, external systems; single source of truth | pp.7, 21, 31 | Diagram plus event catalogue | diagrams/event-storming/, docs/04-events/event-catalogue.md | count >= 50; every event has an aggregate | Not started |
| D06-02 | ARCH | Transaction Processing Saga | p.31 | Saga diagram | diagrams/sequence/ | compensation listed | Not started |
| D06-03 | ARCH | Fraud Investigation Saga with compensation | pp.7, 31 | Saga diagram | diagrams/sequence/ | uses defined services only | Not started |
| D06-04 | ARCH | Card Blocking Saga | p.31 | Saga diagram | diagrams/sequence/ | uses defined services only | Not started |
| D06-05 | ARCH | Five CQRS read models: fraud statistics, geographic heat map (1 min), rule effectiveness, model performance (daily), case backlog | p.31 | Read model specs | docs/04-events/cqrs.md | five present | Not started |
| D06-06 | TECH | Kafka Streams or ksqlDB topology per view: sources, logic, sink | p.32 | Topology specs | docs/04-events/cqrs.md | each view has all three | Not started |

## Days 7-9: detection engineering (Level 3, 200 points)

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| D07-01 | TECH | Rule schema: field, 10 operators (eq neq gt gte lt lte in not_in between regex), values, temporal_window (count sum avg max min), AND/OR/NOT unlimited nesting, 5 entity scopes, 5 actions, metadata, max_evaluation_time_ms; extensible | pp.9, 32 | Schema spec | configs/rules/, docs/06-rules/ | covers every listed field | Not started |
| D07-02 | TECH | JSON Schema for validation | pp.10, 32 | rule.schema.json | configs/rules/ | ajv validates all samples | Not started |
| D07-03 | TECH | 20 rules: 5 velocity, 3 amount, 3 geographic, 3 MCC, 2 watchlist, 2 behavioural, 2 device/network | p.32 | Rule YAML | configs/rules/ | count by category; schema-valid | Not started |
| D07-04 | ARCH | Lifecycle draft, review, approved, active, deprecated, retired; analyst creates, manager reviews, director approves | p.32 | State machine diagram | diagrams/sequence/ | all transitions have an actor | Not started |
| D07-05 | TECH | Versioning with archive, never delete, rollback to any version | p.32 | Versioning design | docs/06-rules/ | rollback walkthrough | Not started |
| D07-06 | TECH | Simulation: 30-day backtest report with evaluated, flagged, true and false positives, detection rate, FP rate, estimated annual fraud prevented and customer friction | pp.9, 32 | Simulation spec | docs/06-rules/simulation.md | all report fields defined | Not started |
| D07-07 | TECH | A/B shadow mode, 7-day comparison | p.32 | Shadow design | docs/06-rules/ | review | Not started |
| D07-08 | TECH | Per-rule monitoring: trigger rate, TP, FP, latency | p.32 | Monitoring design | docs/06-rules/monitoring.md | metrics named | Not started |
| D08-01 | TECH | Model registry with metadata (type, training date, dataset size, metrics, approver, deployment date) | p.33 | Registry design | docs/07-ml/registry.md | fields present | Not started |
| D08-02 | TECH | Deployment pipeline: train, validate on holdout, stage, 5% canary, full | p.33 | Pipeline diagram | docs/07-ml/ | review | Not started |
| D08-03 | TECH | Inference engine selection with justification; ensemble strategy for supervised, unsupervised, sequence | p.33 | ADR | docs/adr/ | alternatives compared | Not started |
| D08-04 | TECH | Two-tier feature store: daily Spark batch to PostgreSQL then Redis at midnight; real-time Kafka Streams to Redis with TTL; Redis key schema and eviction | pp.33, 40 | Feature store design | docs/07-ml/feature-store.md | feature list with tier and TTL | Not started |
| D08-05 | TECH | Monitoring: PSI hourly alert at PSI > 0.25; KS on prediction drift; performance vs labels (30-90 day lag); retrain on PSI > 0.25, weekly detection below 90%, or 90 days | p.33 | Monitoring spec | docs/07-ml/monitoring.md | label-lag handling explicit | Not started |
| D08-06 | TECH | Champion-challenger shadow, minimum 7 days | p.33 | Framework doc | docs/07-ml/champion-challenger.md | promotion criteria defined | Not started |
| D09-01 | TECH | Graph schema: 9 node types and edge types with properties | pp.33-34 | Schema | docs/08-graph/schema.md | every listed property present | Not started |
| D09-02 | TECH | At least 5 Cypher patterns with sample queries, inputs, expected outputs | p.34 | Cypher file | docs/08-graph/queries.md | executed on sample data | Not started |
| D09-03 | TECH | At least 3 fraud topology templates | p.12 | Templates | docs/08-graph/templates.md | each has a Cypher match | Not started |
| D09-04 | ARCH | Sync strategy: Kafka consumer from transactions.enriched, daily reconciliation, 180-day pruning with cold archive, read replica, indexes (card_hash, device_fingerprint, ip_hash; full-text on merchant name) | p.34 | Sync architecture | docs/08-graph/sync.md | each of the five parts present | Not started |
| D09-05 | RES | Evaluate sync vs async graph update; choose with quantified justification; reconciliation if async | p.12 | Evaluation | docs/08-graph/sync.md | numbers stated with provenance label | Not started |
| D09-06 | TECH | Louvain modularity threshold; temporal query for more than 10 new connections in 7 days | p.11 | Threshold and query | docs/08-graph/queries.md | executed | Not started |

## Days 10-15: resilience, operations, delivery (Levels 4-6, 450 points)

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| D10-01 | SEC | Istio config: DestinationRules, VirtualServices, AuthorizationPolicies, PeerAuthentication (strict mTLS) | pp.14, 35 | YAML | configs/istio/ | istioctl analyze | Not started |
| D10-02 | SEC | Service communication matrix (least privilege) | p.35 | Matrix | docs/10-security/comm-matrix.md | matches AuthorizationPolicies and NetworkPolicies | Not started |
| D10-03 | SEC | Encryption: AES-256 at rest, mTLS in transit, PAN tokenisation, key rotation via Vault | p.35 | Strategy doc | docs/10-security/encryption.md | review | Not started |
| D10-04 | SEC | Map each PCI DSS requirement to a component | p.35 | Mapping table | docs/10-security/pci-dss-mapping.md | all requirement families covered; version stated | Not started |
| D10-05 | SEC | Vault key-management design | p.40 | Design | docs/10-security/vault.md | review | Not started |
| D11-01 | TECH | Gateway config: routing, authentication, request transformation | p.35 | Config doc | configs/gateway/ | config lint | Not started |
| D11-02 | TECH | Five rate-limit tiers (per-merchant, per-IP, per-endpoint, global, adaptive); Redis atomic counters; X-RateLimit headers | pp.14-15, 35 | Policy spec | docs/05-apis/rate-limiting.md | each tier has numbers | Not started |
| D11-03 | TECH | Gateway-level circuit breaker config | p.35 | Config | configs/gateway/ | thresholds stated | Not started |
| D11-04 | SEC | Authentication flow diagrams | p.35 | Diagrams | diagrams/security/ | render | Not started |
| D12-01 | TECH | Four Grafana dashboards: Transaction Processing, Fraud Detection, Case Management, Infrastructure | p.35 | Specs and JSON | configs/grafana/ | JSON loads | Not started |
| D12-02 | TECH | Prometheus recording and alert rules with severity routing | pp.15, 35 | Rules | configs/prometheus/ | promtool check rules | Not started |
| D12-03 | TECH | Runbooks for P1 and P2 alerts (symptoms, diagnosis, remediation, escalation) | pp.15, 35 | Runbooks | docs/12-observability/runbooks/ | one per alert | Not started |
| D13-01 | TECH | Structured logging standard: JSON, mandatory fields, PII masking, retention | p.36 | Spec | docs/12-observability/logging.md | sample log line | Not started |
| D13-02 | TECH | OpenTelemetry config: sampling, custom span attributes, storage | p.36 | Config | configs/ | review | Not started |
| D13-03 | TECH | SLA document: targets, measurement method, error budget policy | p.36 | sla.md | docs/12-observability/sla.md | consistent with D03-03 | Not started |
| D14-01 | TECH | CI/CD per service: source, build, test, scan, stage, canary, production | p.36 | Pipeline design | docs/11-infrastructure/cicd.md | stage list complete | Not started |
| D14-02 | ARCH | Multi-region topology with DR | pp.17, 36 | Diagram | diagrams/deployment/ | matches A-27 | Not started |
| D14-03 | ARCH | Failover runbook: detection, decision matrix, execution, verification, rollback; RPO/RTO | pp.17, 36 | Runbook | docs/13-dr/failover-runbook.md | five sections present | Not started |
| D14-04 | TECH | Dockerfiles and K8s manifests for 2 services | pp.36, 40 | Samples | samples/ | build, size, kubeconform | Not started |
| D14-05 | OPT | Helm chart for 1 service (bonus) | p.40 | Chart | samples/ | helm lint | Not started |
| D15-01 | SUB | Master Architecture Document with TOC, cross-references, consistent format | p.36 | MASTER_ARCHITECTURE | docs/MASTER_ARCHITECTURE.md | TOC links resolve | Not started |
| D15-02 | SUB | Self-review against the 1000-point rubric | p.36 | Review | docs/ | per-dimension evidence | Not started |
| D15-03 | ARCH | Diagram and document consistency (service names, flows) | p.36 | Consistency report | docs/ | registry cross-check | Not started |
| D15-04 | RES | Check for 5 embedded errors; document in /docs/ERROR_DETECTION.md | p.36 | ERROR_DETECTION.md | docs/ERROR_DETECTION.md | each finding has page evidence | In progress |
| D15-05 | SUB | 15-minute Board presentation: executive summary, architecture overview (C4), detection strategy, resilience and security, operational readiness, risk mitigation | p.36 | Deck and notes | presentation/ | timed run-through | Not started |

## Part C case studies and Part B simulation

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| CS-01 | SIM | Target: (a) alert correlation by store_id, time window, signature hash; (b) auto-escalation when a composite incident spans more than 3 stores or more than 50 terminals; (c) circuit breaker for compromised POS integration points | pp.22-23 | Design | docs/14-case-studies/target.md | each of a, b, c addressed | Not started |
| CS-02 | SIM | Cosmos: (a) geo-velocity consumer, P1 when more than 2 countries in 60 min; (b) SWIFT monitor vs 12-month profile at 3 sigma; (c) switch-vs-core-banking integrity check within 30 s | p.24 | Design | docs/14-case-studies/cosmos.md | a, b, c addressed; partitioning consistent with A-06 | Not started |
| CS-03 | SIM | Netflix: evaluate Resilience4j-style breaker, edge proxy, discovery, chaos; fallback per service with behaviour, accuracy impact, alert | p.25 | Fallback matrix | docs/14-case-studies/fallbacks.md | every service has a row | Not started |
| CS-04 | SIM | Wirecard: audit event schema (13 named fields), append-only store with hash chain, regulator query patterns, retention and pseudonymisation, dual authorisation | p.26 | Audit service design | docs/14-case-studies/wirecard-audit.md | fields match AuditEvent schema | Not started |
| SIM-01 | SIM | Use the ShieldPay simulation or design an original one with the same assessment criteria | p.18 | Simulation doc | docs/15-simulation/ | review | Not started |
| SIM-02 | SIM | Six challenge levels and point allocation (150/200/200/150/150/150) | p.20 | Level mapping | docs/15-simulation/ | deliverables per level present | Not started |
| SIM-03 | SIM | Design addresses Board lenses: CTO, CRO, VP Engineering (30-40 engineers, teams of 3-5), Head of Compliance, CFO | p.19 | Lens checklist | docs/15-simulation/board-lenses.md | one section per lens | Not started |
| SIM-04 | SIM | CFO items: monthly infrastructure cost, fraud-loss reduction ROI, build vs buy, scaling economics | p.19 | Cost and ROI model | docs/15-simulation/cost-model.md | assumptions dated and sourced | Not started |
| SIM-05 | OPT | Badges: Decomposition Master, Event Storm Champion, Latency Hunter, Graph Sleuth, Compliance Architect, Chaos Engineer, Zero-Downtime Deployer, Cost Optimizer (recognition only) | p.21 | Badge evidence index | docs/15-simulation/badges.md | criteria met per badge | Not started |

## Enhancements (not in the brief)

| ID | Class | Requirement | Source | Expected deliverable | Planned location | Validation | Status |
|---|---|---|---|---|---|---|---|
| ENH-01 | OPT | Spec-as-code CI: lint specs, validate rules, render diagrams, cross-check service/topic registry | [ENH] | CI workflow | .github/workflows/ | green run | Not started |
| ENH-02 | OPT | Latency budget simulation for fan-out tail behaviour | [ENH] | Script and report | docs/03-architecture/ | reproducible run | Not started |
| ENH-03 | OPT | Audit hash chain and verifier with tamper demo | [ENH] | Code and tests | reference-impl/ | tests pass | Not started |
| ENH-04 | OPT | Label-lag-aware model monitoring (proxy metrics) | [ENH] | Design | docs/07-ml/monitoring.md | review | Not started |
| ENH-05 | OPT | Thin end-to-end reference slice (ingestion, rules, ML score, risk decision, audit) | [ENH] | Code, compose file, tests | reference-impl/ | e2e test output linked | Not started |
