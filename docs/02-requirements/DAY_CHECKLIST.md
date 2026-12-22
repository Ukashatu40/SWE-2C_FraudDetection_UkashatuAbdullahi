# 15-day checklist v0.1

Commit message form (satisfies both the Day tag and Conventional Commits): `docs: Day01_Domain_Immersion - glossary, monolith analysis, event storming`
Cutoff: 11:59 PM IST each day (2% penalty per late day). Row IDs refer to REQUIREMENTS_TRACEABILITY.md.
Part D assigns no day to the Part C designs, fallback matrix, chaos experiments or cost model. Placement below is a planning choice, marked (placed).

## Day 1 - Day01_Domain_Immersion
- [x] D01-01 glossary, 50+ terms
- [x] D01-02 monolith analysis (capabilities, integrations, pain points)
- [x] D01-03 external integrations list
- [x] D01-04 initial Event Storming export
- [x] SUB-06 work log
- [x] Gate: every fact in B1.1 (p.18) appears in the analysis

## Day 2 - Day02_Service_Decomposition
- [x] D02-01 bounded context map
- [x] D02-02 granularity rationale against six heuristics
- [x] D02-03 context map
- [x] D02-04 C4 L1
- [x] D02-05 service decomposition table
- [x] D02-06 draft C4 L2
- [x] Gate: decide where Card Management and Reference Data live (sagas on pp.7, 31 need a card service)

## Day 3 - Day03_C4_Diagrams
- [x] D03-01 final C4 L2
- [x] D03-02 C4 L3 for four core services
- [x] D03-03 SLA table
- [x] D03-04 polyglot persistence document
- [x] A-04 latency budget v1 (resolve the 100/200 ms conflict explicitly)

## Day 4 - Day04_Kafka_Design
- [x] D04-01 topics (8+), D04-02 nine schemas, D04-03 registry config, D04-04 DLQ
- [x] Gate: one topic naming convention used everywhere (conflict between pp.6-7 and p.30)

## Day 5 - Day05_API_Contracts
- [x] D05-01 and D05-02 OpenAPI with the seven minimum endpoints
- [x] D05-03 and D05-04 six gRPC services with deadlines, retries, status codes
- [x] D05-05 gateway routing, D05-06 auth documentation
- [x] Gate: deadlines add up to the Day 3 budget

## Day 6 - Day06_EDA_Specification
- [x] D06-01 Event Storming, 50+ events
- [x] D06-02 to D06-04 three sagas with compensation
- [x] D06-05 and D06-06 five CQRS views with topologies
- [x] A-10 consistency register
- [x] (placed) CS-04 Audit service design

## Day 7 - Day07_Rule_Engine_Design
- [x] D07-01 to D07-08 schema, JSON Schema, 20 rules, lifecycle, versioning, simulation, shadow, monitoring
- [x] (placed) CS-02 geo-velocity design
- [x] Gate: all 20 rules validate against the schema

## Day 8 - Day08_ML_Architecture
- [x] D08-01 to D08-06 registry, pipeline, engine ADR, feature store, monitoring, champion-challenger
- [x] (placed) CS-03 fallback matrix
- [x] Gate: how drift and performance are monitored given 30-90 day label lag

## Day 9 - Day09_Graph_Analysis_Design
- [x] D09-01 to D09-06 schema, 5+ Cypher, 3 templates, sync, sync-vs-async numbers, thresholds
- [x] Gate: Cypher executed on sample data, output saved

## Day 10 - Day10_Security_Design
- [x] D10-01 to D10-05 Istio, communication matrix, encryption, PCI mapping, Vault
- [x] Gate: regulatory claims carry source and date (RBI 2026 directions, PCI version)

## Day 11 - Day11_Gateway_Design
- [x] D11-01 to D11-04 gateway config, five rate-limit tiers, circuit breaker, auth flows
- [x] Gate: limits tested with two gateways and one Redis

## Day 12 - Day12_Monitoring_Design
- [x] D12-01 to D12-03 four dashboards, Prometheus rules, P1/P2 runbooks
- [x] CS-01 alert correlation and escalation design
- [x] Gate: every alert tested with promtool; routes tested with real Alertmanager

## Day 13 - Day13_Observability_Design
- [x] D13-01 to D13-03 logging, tracing, SLA document
- [x] Gate: SLA numbers identical to Day 3 (check_observability.py compares every number of the Day 3 table)

## Day 14 - Day14_CICD_Deployment
- [x] D14-01 to D14-04 CI/CD, topology, failover runbook, eight Dockerfiles and manifests for every service; D14-05 Helm chart of rule-engine
- [x] A-26 per-service deployment strategy, A-28 eight chaos experiments, three of them run in a local cluster
- [x] SIM-04 cost model (docs/11-infrastructure/cost-model.xlsx, recalculated by LibreOffice and equal to Python)
- [x] Gate: image size measured and recorded (78.8 to 98.3 MB compressed, docs/11-infrastructure/images.md, ADR-001, ADR-027)

## Day 15 - Day15_Final_Assembly
- [ ] D15-01 master document, D15-02 rubric review, D15-03 consistency check
- [ ] D15-04 ERROR_DETECTION.md
- [ ] D15-05 15-minute deck with speaker notes
- [ ] SUB-07 to SUB-11 naming, consolidated PDFs, README, transfer, AI_USAGE
