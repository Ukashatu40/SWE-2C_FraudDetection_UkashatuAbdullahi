# Self-review against the 1000-point rubric

Brief p.36: "Self-review against the 1000-point rubric." Day 15, 2026-12-22.

The brief describes its rubric twice and does not connect the two: 1000 points by challenge level (p.20), and seven unweighted dimensions (p.43; finding 15 of [ERROR_DETECTION](ERROR_DETECTION.md)). Part 1 scores by level, because only there are points given. Part 2 reviews the seven dimensions without points. Part 3 checks the eight badges (p.21), part 4 the submission rules.

The scores are my judgement, made to be checked, not a claim. Where a deliverable exists but its evidence is a simulation or an estimate, I took points off.

## 1. By challenge level (p.20)

| Level | Days | Points | Delivered | Evidence that it works | Gaps that cost points | Self-score |
|---|---|---:|---|---|---|---:|
| 1 Decomposition | 1-3 | 150 | Glossary, monolith analysis, 9 bounded contexts, 12 services with a trade-off per boundary, C4 level 1, 2 and level 3 for 5 services (4 required), SLA table, latency budget, persistence | Context map and C4 checked against topics and RPC policies by script; synchronous calls checked for cycles; latency budget partly MEASURED | Team sizes and peak load are ASSUMED; diagrams in Mermaid, not the C4 shapes of Structurizr ([ADR-003](adr/ADR-003-diagram-tooling.md)) | 135 |
| 2 Communication | 4-6 | 200 | 13 topics (8 required) and 10 DLQs, Protobuf event schemas, OpenAPI 3.0, gRPC contracts, 117 events with aggregates and policies (50 required), 3 sagas with compensation, 5 read models, audit design | Schemas compile and round-trip; topology sized by script; sagas and read models checked against the event model; outbox and Kafka run in the smoke test and in a Testcontainers test | Kafka never ran beyond one broker; read models are specified, not running | 180 |
| 3 Detection engineering | 7-9 | 200 | Rule schema and 20 rules, lifecycle, simulation, shadow mode; ML serving, registry, feature store, drift, champion and challenger; graph schema, 5+ Cypher queries, templates, sync, pruning | rule-engine, feature-store, anomaly-detection, graph-analysis and risk-scoring run with real Redis, Neo4j and Kafka; trained models; every Cypher query executed with output saved | All detection figures come from synthetic data (SIMULATED); the sequence model is designed, not built; rules alone caught 67.6% in the backtest with untuned limits | 170 |
| 4 Resilience and security | 10-11 | 150 | Istio policies, mTLS, communication matrix, encryption, Vault, PCI DSS, RBI and GDPR mapping; gateway, five rate-limit tiers, circuit breakers, authentication flows | 238 identity and method combinations behaved as designed in a cluster; Vault policies in a container; two Envoy gateways with one Redis kept the limits | No cloud KMS or HSM; tokenisation vault and identity provider are stand-ins | 135 |
| 5 Observability and operations | 12-13 | 150 | 4 Grafana dashboards, 76 alerts, runbooks for every P1 and P2, logging standard with masks, tracing, SLA specification, Target case | 180 promtool tests; the alert path through real Alertmanager; dashboards filled by the running platform; one trace across 8 services; masks tested in three languages | Elasticsearch and long-term metrics storage not run; alert thresholds not tuned on real traffic | 135 |
| 6 Deployment and presentation | 14-15 | 150 | CI/CD with error budget gate, 8 Dockerfiles, Kubernetes files for all services, Helm chart, multi-region topology, DR plan, failover runbook, 8 chaos experiments, cost model, Master Document, deck | 8 images below 100 MB; rolling, blue-green and 3 chaos experiments under load in k3s; cost workbook recalculated and equal to Python | No cloud: failover and 5 experiments are specified only; the deck is not yet rehearsed in front of people; no video | 125 |
| **Total** | | **1000** | | | | **880** |

## 2. The seven dimensions (p.43)

| Dimension | Strongest evidence | Weakest point |
|---|---|---|
| Problem understanding | Every requirement of the brief has a row in the [traceability matrix](02-requirements/REQUIREMENTS_TRACEABILITY.md) with page, location and validation; the brief's own errors are found and corrected ([ERROR_DETECTION](ERROR_DETECTION.md)) | The monolith is known only from pp.18-19; its costs are ASSUMED |
| Solution quality | Specifications are YAML sources checked against each other by 38 automated checks; 8 services run with 239 tests | Six services are specified, not coded |
| Research and analysis | Regulatory claims checked against RBI, PCI SSC and AWS sources with dates; case study figures checked against reports | Detection results from synthetic data only |
| Presentation and clarity | One Master Document with cross-references; every number labelled; diagrams generated from sources | 400+ pages in total; a reader needs the Master Document to find a way in |
| Innovation and creativity | Velocity counted at decision time; a probe that replays attacks every 5 minutes instead of waiting for labels; the error budget gate | Several ideas are standard practice applied carefully rather than new |
| Feasibility and practicality | Measured images, releases and chaos experiments; a migration with exit gates and a way back; cost per payment | Production latency and failover time are not measured |
| CV alignment | Java 25, Spring Boot, gRPC, Kafka, Redis, Neo4j, ONNX, Istio, Envoy, Vault, Prometheus, OpenTelemetry, Kubernetes, Argo Rollouts, used in running code | Cloud services (Aurora, MSK, ElastiCache, Route 53) only designed |

## 3. Badges (p.21)

| Badge | Criterion of p.21 | Evidence | Judgement |
|---|---|---|---|
| Decomposition Master | 8-12 services, justified boundaries, no circular dependencies, trade-off per boundary | 12 services; [decomposition](03-architecture/service-decomposition.md) with an alternative per boundary; the consistency check proves the synchronous calls have no cycle | Met |
| Event Storm Champion | 50+ events, aggregates, policies, external systems | 117 events, 106 commands, 37 policies, 9 external systems in the [event model](../configs/events/event-model.yaml); diagrams generated from it | Met |
| Latency Hunter | Budget per service per hop, with justification per component | [Latency budget](03-architecture/latency-budget.md): network, serialisation, processing and store per hop; deadlines derived and checked; first figures MEASURED | Met (production figures are estimates) |
| Graph Sleuth | 3+ novel ring queries with sample data and expected results | [Templates](08-graph/templates.md) and [queries](08-graph/queries.md), executed on sample data with saved output; [graph study](08-graph/graph-study.md) | Met |
| Compliance Architect | PCI DSS, RBI and GDPR mapped to components | [PCI DSS mapping](10-security/pci-dss-mapping.md), [compliance by jurisdiction](10-security/compliance.md), with evidence and gaps per requirement | Met |
| Chaos Engineer | 5+ experiments, expected behaviour, detecting signals | 8 [experiments](13-dr/chaos.md) with hypotheses, alerts and dashboards; 3 run under load | Met |
| Zero-Downtime Deployer | Provably zero message loss during rolling updates | Step-by-step proof in [CI/CD](11-infrastructure/cicd.md), each step tied to code; Kafka outage test with real PostgreSQL and Kafka; 0 failed calls in rolling and blue-green releases | Partly: ingestion pods were not replaced under load in the cluster |
| Cost Optimizer | Cost estimate with cost per payment and comparison with legacy | [Cost model](11-infrastructure/cost-model.md): 0.00167 USD a payment against 0.00151 for the legacy system (ASSUMED legacy costs), scaling to 10x | Met |

## 4. Submission rules

| Rule | Page | State |
|---|---|---|
| Repository name SWE-2C_FraudDetection_[YourFullName] | p.40 | Met |
| Folders /docs /diagrams /api-specs /configs /samples /presentation /daily-commits and README.md | p.40 | Met |
| Conventional Commits, one tag per day | pp.38, 40 | Met: 14 tags so far, Day15_Final_Assembly after this review |
| Commit daily by 11:59 PM IST | p.27 | To be confirmed by the owner: the 14 day tags fall on 8 calendar dates between 29 November and 22 December, so whether each was on time depends on the start date set by the programme |
| File names ProjectCode_YourName_DeliverableName | p.37 | Met: `463549C_UkashatuAbdullahi_MasterArchitectureDocument.pdf`, `463549C_UkashatuAbdullahi_BoardPresentation.pptx` and `.pdf`, `463549C_UkashatuAbdullahi_CostModel.xlsx` |
| One or two PDFs and one Excel file, labelled by day and topic, readable, no password | p.37 | Met: two PDFs (Master Document with every day labelled; Board presentation) and one workbook |
| Acknowledge AI use | p.41 | [AI_USAGE](AI_USAGE.md); the owner's column needs the owner |
| Transfer to ZethetaIntern | p.37 | Owner's action, after the final commit |
| Video walkthrough (bonus) | p.36 | Not made |
