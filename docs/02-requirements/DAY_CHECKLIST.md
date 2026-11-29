# 15-day checklist v0.1

Commit message form (satisfies both the Day tag and Conventional Commits): `docs: Day01_Domain_Immersion - glossary, monolith analysis, event storming`
Cutoff: 11:59 PM IST each day (2% penalty per late day). Row IDs refer to REQUIREMENTS_TRACEABILITY.md.
Part D assigns no day to the Part C designs, fallback matrix, chaos experiments or cost model. Placement below is a planning choice, marked (placed).

## Day 1 - Day01_Domain_Immersion
- [ ] D01-01 glossary, 50+ terms
- [ ] D01-02 monolith analysis (capabilities, integrations, pain points)
- [ ] D01-03 external integrations list
- [ ] D01-04 initial Event Storming export
- [ ] SUB-06 work log
- [ ] Gate: every fact in B1.1 (p.18) appears in the analysis

## Day 2 - Day02_Service_Decomposition
- [ ] D02-01 bounded context map
- [ ] D02-02 granularity rationale against six heuristics
- [ ] D02-03 context map
- [ ] D02-04 C4 L1
- [ ] D02-05 service decomposition table
- [ ] D02-06 draft C4 L2
- [ ] Gate: decide where Card Management and Reference Data live (sagas on pp.7, 31 need a card service)

## Day 3 - Day03_C4_Diagrams
- [ ] D03-01 final C4 L2
- [ ] D03-02 C4 L3 for four core services
- [ ] D03-03 SLA table
- [ ] D03-04 polyglot persistence document
- [ ] A-04 latency budget v1 (resolve the 100/200 ms conflict explicitly)

## Day 4 - Day04_Kafka_Design
- [ ] D04-01 topics (8+), D04-02 nine schemas, D04-03 registry config, D04-04 DLQ
- [ ] Gate: one topic naming convention used everywhere (conflict between pp.6-7 and p.30)

## Day 5 - Day05_API_Contracts
- [ ] D05-01 and D05-02 OpenAPI with the seven minimum endpoints
- [ ] D05-03 and D05-04 six gRPC services with deadlines, retries, status codes
- [ ] D05-05 gateway routing, D05-06 auth documentation
- [ ] Gate: deadlines add up to the Day 3 budget

## Day 6 - Day06_EDA_Specification
- [ ] D06-01 Event Storming, 50+ events
- [ ] D06-02 to D06-04 three sagas with compensation
- [ ] D06-05 and D06-06 five CQRS views with topologies
- [ ] A-10 consistency register
- [ ] (placed) CS-04 Audit service design

## Day 7 - Day07_Rule_Engine_Design
- [ ] D07-01 to D07-08 schema, JSON Schema, 20 rules, lifecycle, versioning, simulation, shadow, monitoring
- [ ] (placed) CS-02 geo-velocity design
- [ ] Gate: all 20 rules validate against the schema

## Day 8 - Day08_ML_Architecture
- [ ] D08-01 to D08-06 registry, pipeline, engine ADR, feature store, monitoring, champion-challenger
- [ ] (placed) CS-03 fallback matrix
- [ ] Gate: how drift and performance are monitored given 30-90 day label lag

## Day 9 - Day09_Graph_Analysis_Design
- [ ] D09-01 to D09-06 schema, 5+ Cypher, 3 templates, sync, sync-vs-async numbers, thresholds
- [ ] Gate: Cypher executed on sample data, output saved

## Day 10 - Day10_Security_Design
- [ ] D10-01 to D10-05 Istio, communication matrix, encryption, PCI mapping, Vault
- [ ] Gate: regulatory claims carry source and date (RBI 2026 directions, PCI version)

## Day 11 - Day11_Gateway_Design
- [ ] D11-01 to D11-04 gateway config, five rate-limit tiers, circuit breaker, auth flows

## Day 12 - Day12_Monitoring_Design
- [ ] D12-01 to D12-03 four dashboards, Prometheus rules, P1/P2 runbooks
- [ ] (placed) CS-01 alert correlation and escalation design

## Day 13 - Day13_Observability_Design
- [ ] D13-01 to D13-03 logging, tracing, SLA document
- [ ] Gate: SLA numbers identical to Day 3

## Day 14 - Day14_CICD_Deployment
- [ ] D14-01 to D14-04 CI/CD, topology, failover runbook, two Dockerfile and manifest sets
- [ ] A-26 per-service deployment strategy, A-28 five chaos experiments (placed)
- [ ] SIM-04 cost model (placed)
- [ ] Gate: image size measured and recorded

## Day 15 - Day15_Final_Assembly
- [ ] D15-01 master document, D15-02 rubric review, D15-03 consistency check
- [ ] D15-04 ERROR_DETECTION.md
- [ ] D15-05 15-minute deck with speaker notes
- [ ] SUB-07 to SUB-11 naming, consolidated PDFs, README, transfer, AI_USAGE
