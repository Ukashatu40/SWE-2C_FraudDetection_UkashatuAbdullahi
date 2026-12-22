# Master Architecture Document

ShieldPay real-time fraud detection platform. Zetheta assessment 463549C, project SWE-2C. Day 15 (brief p.36).

This document is the entry point. It states the architecture in one place, gives the reasons in a sentence each, and links to the document where each part is specified, tested and argued. The consolidated PDF (`docs/463549C_UkashatuAbdullahi_MasterArchitectureDocument.pdf`) prints this document first, then every document of Days 1 to 14 in order, each labelled with its day and topic (brief p.37).

**Labels.** Every number carries its origin: **[PDF]** from the brief, **TARGET** a goal, **ESTIMATE** reasoned, **ASSUMED** an input I chose, **SIMULATED** from a model on synthetic data, **MEASURED** from a run (on one laptop unless said otherwise). Measured latencies are from one laptop and one caller; they show that the design works, not what production achieves.

## Contents

1. [Executive summary](#1-executive-summary)
2. [The problem](#2-the-problem)
3. [Services and boundaries](#3-services-and-boundaries)
4. [The decision path](#4-the-decision-path)
5. [Communication: events, contracts, sagas, read models, audit](#5-communication-events-contracts-sagas-read-models-audit)
6. [Detection: rules, machine learning, graph, risk score](#6-detection-rules-machine-learning-graph-risk-score)
7. [Security, compliance and the gateway](#7-security-compliance-and-the-gateway)
8. [Operations: monitoring, logging, tracing, SLAs](#8-operations-monitoring-logging-tracing-slas)
9. [Delivery, disaster recovery and cost](#9-delivery-disaster-recovery-and-cost)
10. [Migration from the monolith](#10-migration-from-the-monolith)
11. [What the four case studies changed](#11-what-the-four-case-studies-changed)
12. [Answers by Board member](#12-answers-by-board-member)
13. [Risks, limits and what is not built](#13-risks-limits-and-what-is-not-built)
14. [Decisions](#14-decisions)
15. [Deliverables by day](#15-deliverables-by-day)

## 1. Executive summary

The monolith scores payments in a batch every 15 minutes. Attackers learned to fit 10 to 20 frauds into that gap, and losses rose from 12 to 53 crore INR a quarter while false positives rose from 0.3% to 2.1% [PDF p.19]. The new platform decides every payment before it is approved, within 100 ms at the 99th percentile [PDF p.6], using three independent kinds of evidence:

- **Rules** for known patterns: 20 rules in a versioned YAML catalogue, three-valued logic, a four-eyes lifecycle and shadow mode.
- **Machine learning** for unknown patterns: a supervised model and an isolation forest in ONNX Runtime inside the Java service, with SHAP explanations.
- **Graph analysis** for organised fraud: Neo4j with bounded lookups on the decision path and community detection off it.

Risk scoring combines them into one score with a written explanation. Every decision, rule change and model release is written to a hash-chained audit store.

| | Result |
|---|---|
| Services | 12 business services in 9 bounded contexts, plus the gateway, its guard and a detection probe: 15 deployable units |
| Decision path | 100 ms p99 TARGET [PDF]; whole path through ingestion p50 14.3 ms, p99 31.8 ms MEASURED (laptop, smoke test of 2026-12-22) |
| Detection | Champion model 2026.12.2: ROC AUC 0.987, recall 92.3% with 0.5% of genuine payments flagged (SIMULATED, synthetic data, [model report](07-ml/model-report.md)) |
| Resilience | 0 calls without an answer in 39,178 calls through a rolling update, a blue-green release and three chaos experiments (MEASURED, k3s, [deployment](11-infrastructure/deployment.md)) |
| Cost | 121,806 USD a month for three cells, 0.00167 USD a payment; 10 times the payments for 1.62 times the cost (ESTIMATE, list prices, [cost model](11-infrastructure/cost-model.md)) |
| Return | payback 1.5 to 2.8 months after the cut-over (ASSUMED loss reductions) |

What is built and runs: eight Java services (23 Maven modules) with 239 tests, eight container images below 100 MB compressed, the Kubernetes files for every service, and 38 automated checks that keep the specifications consistent. What is not built: nothing runs in a cloud; case-management, notification, analytics, customer-profile, reference-data and audit-compliance are specified, not coded ([section 13](#13-risks-limits-and-what-is-not-built)).

## 2. The problem

[Monolith analysis](01-domain/monolith-analysis.md), [glossary](01-domain/glossary.md) (Day 1).

The legacy system [PDF pp.18-19] is one Java application on Oracle, with more than 500 rules in code, a nightly batch model and scoring every 15 minutes. Its four failures drive the design:

| Failure of the monolith | Answer |
|---|---|
| Scoring 15 minutes after the payment | Synchronous decision before approval ([latency budget](03-architecture/latency-budget.md)) |
| Rules in Java code, changed by release | Rules as data, with a lifecycle, simulation and shadow mode ([rule engine](06-rules/rule-engine-design.md)) |
| One process: a slow model stops everything | Services with deadlines and a fallback for each ([fallbacks](14-case-studies/fallbacks.md)) |
| No explanation, no tamper-proof record | An explanation per decision and a hash-chained audit store ([audit](06-compliance/audit-service-design.md)) |

## 3. Services and boundaries

[Bounded contexts](03-architecture/bounded-contexts.md), [service decomposition](03-architecture/service-decomposition.md), [ADR-002](adr/ADR-002-service-decomposition.md) (Day 2); C4 levels 1 to 3 (Days 2 and 3).

Overview of zones and main flows; every connection is in the [container diagram](../diagrams/c4/c4-l2-container.md). Solid: synchronous call on the decision path. Dashed: Kafka.

```mermaid
flowchart LR
  client(["Acquirers, channels"]) --> gw
  subgraph edge[Edge]
    gw[api-gateway] --- guard[gateway-guard]
  end
  subgraph card[Card data]
    ti[transaction-ingestion]
  end
  subgraph decision[Decision]
    rs[risk-scoring]
    re[rule-engine]
    ad[anomaly-detection]
    ga[graph-analysis]
    fs[feature-store]
  end
  subgraph business[Business]
    cp[customer-profile]
    rd[reference-data]
    cm[case-management]
    nt[notification]
    an[analytics]
  end
  subgraph audit[Audit]
    ac[audit-compliance]
  end
  gw --> ti
  ti --> cp
  ti --> rs
  rs --> re
  rs --> ad
  rs --> ga
  re --> fs
  ad --> fs
  ti -.->|"fraud.transactions.enriched"| ga
  rs -.->|"fraud.alerts"| cm
  rs -.->|"fraud.notifications"| nt
  cm -.->|"fraud.notifications"| nt
  rs -.->|"fraud.decisions"| an
  decision -.->|"fraud.audit.events, from every service"| ac
```

Twelve services, inside the 8 to 12 of the brief [PDF p.5]:

| Zone | Services |
|---|---|
| Edge | api-gateway (Envoy), gateway-guard |
| Card data | transaction-ingestion |
| Decision | rule-engine, anomaly-detection, graph-analysis, feature-store, risk-scoring |
| Business | customer-profile, reference-data, case-management, notification, analytics |
| Audit | audit-compliance |

Each boundary was tested against an alternative ([decomposition, section 3](03-architecture/service-decomposition.md)). The main ones:
- rule-engine, anomaly-detection and graph-analysis are separate, because their compute differs (a CPU-light evaluator, a model in memory, a graph database) and one must be able to fail without the others (BD1);
- feature-store is separate from customer-profile, because it is written on every payment and read within 10 ms (BD3);
- the brief's Card Management Service is a module of case-management that sends commands to the issuer's card system (BD5).

Inside each Java service the code follows ports and adapters ([ADR-012](adr/ADR-012-ports-and-adapters.md)): the domain has no framework, and an architecture test fails the build if it imports one. Eight teams of 3 to 5 own the services, 31 engineers in total (ASSUMED, [section 5](03-architecture/service-decomposition.md#5-team-ownership-assumption)).

Persistence follows the data, one database per service ([persistence](03-architecture/persistence.md)): PostgreSQL for transactions, cases and audit; Redis (Valkey) for features and limits; Neo4j for the graph; Elasticsearch for logs; Kafka as the log of events.

## 4. The decision path

[Latency budget](03-architecture/latency-budget.md), [SLAs](03-architecture/sla.md), [ADR-004](adr/ADR-004-critical-path-orchestration.md) (Day 3).

transaction-ingestion validates and stores the payment, then calls risk-scoring. risk-scoring asks rule-engine, anomaly-detection and graph-analysis **at the same time**, each with its own deadline, and decides with what has arrived. The p.31 saga lists the steps in sequence; done in sequence they would not fit 100 ms. The graph is updated asynchronously, 1 to 5 s later ([ADR-017](adr/ADR-017-asynchronous-graph-update.md)).

Two scopes, both from the brief: the **decision path** (ingestion to decision, 100 ms p99 [PDF p.6]) and **end to end** (gateway in to gateway out, 200 ms p99 [PDF p.15]). Every hop has a budget, a deadline derived from it, and a fallback; a script checks that the deadlines in the gRPC policies add up ([gRPC contracts](05-apis/grpc-contracts.md)). A missing engine never blocks a decision: it makes the decision stricter (section 6).

## 5. Communication: events, contracts, sagas, read models, audit

Days 4 to 6.

- **Kafka** ([topology](04-events/kafka-topology.md)): 13 topics named `fraud.<entity>.<event>`, keyed by `card_number_hash` so that one card's events stay in order [PDF pp.6-7], sized for 3,000 TPS (ASSUMED peak). Events use Protobuf with a schema registry and transitive compatibility ([schemas](04-events/event-schemas.md)). One DLQ per consuming service; an outage of a dependency pauses the consumer instead of filling the DLQ ([DLQ strategy](04-events/dlq-strategy.md)).
- **Delivery guarantee**: services write the event to an outbox in the same transaction as their data; consumers are idempotent ([ADR-005](adr/ADR-005-event-format-and-delivery.md)).
- **Contracts** (Day 5): REST at the edge from [one OpenAPI file](../api-specs/openapi/fraud-api.v1.yaml), transcoded to gRPC, so there is one contract per operation ([ADR-006](adr/ADR-006-edge-rest-via-grpc-transcoding.md)). Retries only on UNAVAILABLE and only for idempotent calls.
- **Event model** (Day 6): 117 domain events, 106 commands and 37 policies with their aggregates and 9 external systems (50 events required), in [one YAML file](../configs/events/event-model.yaml) from which the Event Storming diagrams and the [catalogue](04-events/event-catalogue.md) are generated.
- **Sagas** ([sagas](04-events/sagas.md), [ADR-007](adr/ADR-007-saga-orchestration-and-compensation.md)): the transaction saga is the synchronous decision path; investigation and card blocking are orchestrated by case-management. The card block is the pivot: after it there is no automatic reversal.
- **Read models** ([CQRS](04-events/cqrs-read-models.md), [ADR-008](adr/ADR-008-stream-processing-for-read-models.md)): six views with Kafka Streams: the five of p.31 and a timeline per case. Any metric that needs a fraud label is a daily batch, because labels arrive 30 to 90 days later [PDF p.33].
- **Audit** ([audit service](06-compliance/audit-service-design.md), [ADR-009](adr/ADR-009-audit-store-of-record-and-erasure.md)): append-only PostgreSQL, a hash chain per jurisdiction, signed Merkle roots anchored daily in a second account. Erasure under GDPR deletes the token mapping, never the entry.

## 6. Detection: rules, machine learning, graph, risk score

Days 7 to 9.

**Rules** ([design](06-rules/rule-engine-design.md), [catalogue](06-rules/rule-catalogue.md), [ADR-011](adr/ADR-011-own-rule-evaluator.md)). 20 rules in the categories of p.32, validated by a JSON Schema. A missing input makes a condition unknown, and a rule triggers only when it is true. Velocity counters are recorded in feature-store during the decision, atomically by a Redis script ([ADR-010](adr/ADR-010-velocity-counters-at-decision-time.md)), so a burst of frauds is counted before Kafka delivers anything. New rules run 7 days in shadow; three different people write, review and approve ([lifecycle](06-rules/lifecycle-and-versions.md)). Rule sets switch blue-green, all or nothing. Evaluate p99 4.6 to 5.1 ms (MEASURED, Day 7).

**Machine learning** ([serving](07-ml/serving.md), [ADR-013](adr/ADR-013-inference-engine.md), [ADR-014](adr/ADR-014-ensemble-and-explanation.md)). ONNX Runtime inside the Java service: no network hop for inference. A supervised model and an isolation forest are stacked, with a minimum score for very unusual payments, because stacking would ignore the model without labels. SHAP values per decision. Drift (PSI, KS) is checked hourly; a challenger replaces the champion only after a significant gain on whole cards ([champion and challenger](07-ml/champion-challenger.md)). Results on synthetic data are in the [model report](07-ml/model-report.md) (SIMULATED).

**Graph** ([design](08-graph/graph-design.md), [schema](08-graph/schema.md), [queries with results](08-graph/queries.md), [ADR-016](adr/ADR-016-graph-database.md)). Nine node types; the decision path runs bounded lookups from the payment (at most two steps; crowded nodes such as a mobile network are not followed); community detection, PageRank and centrality run on a replica and store their results. Every query was executed on sample data with its output saved. Modularity judges the whole partition, conductance one community (finding 14 of [ERROR_DETECTION](ERROR_DETECTION.md)).

**Risk score** ([design](09-risk-scoring/risk-scoring-design.md), [ADR-015](adr/ADR-015-score-aggregation-and-fallback-limits.md)). Bayesian aggregation in log-odds by default, weighted and maximum as options, all in [policy.yaml](../configs/risk-scoring/policy.yaml) per market, channel and product. Bands of p.12: 0-199 approve, 200-599 step-up, 600-799 review, 800-1000 decline. Steps after the engines answer are pure functions, so any past decision can be recalculated. A missing engine raises the score by a margin; one step from a confirmed fraudster always means at least a step-up.

**Fallbacks** ([every service](14-case-studies/fallbacks.md)): for each of the 12 services, the behaviour, the effect on detection and the alert that fires [PDF p.25].

## 7. Security, compliance and the gateway

Days 10 and 11.

- **Card data boundary** ([ADR-018](adr/ADR-018-card-data-boundary.md)): tokens first. A card number needs its own scope and a client certificate, and ends in transaction-ingestion as a keyed hash; nothing after it sees a card number. That keeps the PCI DSS scope to one service.
- **Mesh** ([service mesh](10-security/service-mesh.md), [communication matrix](10-security/comm-matrix.md), [ADR-020](adr/ADR-020-mesh-and-keys.md)): Istio with strict mTLS. Authorization policies, NetworkPolicies, Kafka ACLs and Vault policies are generated from one matrix. In a cluster, 238 combinations of identity and method behaved as designed: 20 allowed, 218 refused (MEASURED, [mesh test](10-security/mesh-test-report.md)).
- **Keys** ([Vault](10-security/vault.md), [encryption](10-security/encryption.md)): envelope encryption, rotation, dynamic database credentials.
- **Compliance** ([PCI DSS mapping](10-security/pci-dss-mapping.md), [by jurisdiction](10-security/compliance.md)): each requirement mapped to the component that meets it, with evidence and gaps; RBI, GDPR and Singapore's PDPA side by side. India's second site is in India, not Singapore ([ADR-019](adr/ADR-019-one-cell-per-jurisdiction.md), finding 6 of [ERROR_DETECTION](ERROR_DETECTION.md)).
- **Gateway** ([design](05-apis/gateway-design.md), [rate limiting](05-apis/rate-limiting.md), [ADR-021](adr/ADR-021-edge-proxy.md), [ADR-022](adr/ADR-022-rate-limiting.md)): Envoy with a small Java guard for keys and limits; five tiers of limits in Redis. The limit per IP counts only requests without valid credentials, or no acquirer could work. Two gateways sharing one Redis kept the limit (101 of 600 passed at 100/s; MEASURED, [test report](05-apis/gateway-test-report.md)).

## 8. Operations: monitoring, logging, tracing, SLAs

Days 12 and 13.

- **Monitoring** ([design](12-observability/monitoring-design.md), [alerts](12-observability/alerts.md), [dashboards](12-observability/dashboards.md), [runbooks](12-observability/runbooks/README.md)): four Grafana dashboards, 76 alerts with 182 promtool test cases, a runbook for every P1 and P2. An alert names the alerts that follow from it, so one cause pages once ([ADR-023](adr/ADR-023-alert-routing.md)). The P1 on detection rate uses a replay of six known attacks every 5 minutes, because true labels are a month late ([ADR-024](adr/ADR-024-detection-rate-alert.md)).
- **Logging** ([standard](12-observability/logging.md), [ADR-026](adr/ADR-026-log-standard.md)): JSON with mandatory fields; card and Aadhaar numbers masked in Java, Fluent Bit and Python, tested on the same lines.
- **Tracing** ([tracing](12-observability/tracing.md), [ADR-025](adr/ADR-025-tail-sampling.md)): OpenTelemetry across gRPC, the outbox and Kafka; tail sampling keeps every error, every decision other than an approval, and 2% of the rest. One payment's trace covers 8 services and 38 spans (MEASURED).
- **SLAs** ([specification](12-observability/sla.md)): per service and per hop, counted in requests, with error budget policies.

## 9. Delivery, disaster recovery and cost

Day 14.

- **Pipeline** ([CI/CD](11-infrastructure/cicd.md)): the seven stages of p.36. A gate asks Prometheus how much error budget is left: above 50% used only canaries, above 100% only rollbacks.
- **Images** ([images](11-infrastructure/images.md), [ADR-027](adr/ADR-027-images.md)): eight images, 78.8 to 98.3 MB compressed (MEASURED), distroless, user 1000, a jlink runtime.
- **Releases** ([deployment](11-infrastructure/deployment.md), [ADR-028](adr/ADR-028-environments-and-releases.md)): Argo Rollouts. Canary for anomaly-detection, blue-green for rule-engine, rolling for the rest [PDF p.17]; schema changes expand and contract. Environments are separate clusters with the same namespaces.
- **Disaster recovery** ([DR plan](13-dr/dr-plan.md), [failover runbook](13-dr/failover-runbook.md), [ADR-029](adr/ADR-029-failover-and-error-budget.md)): one cell per jurisdiction (India, Singapore, EU), each with a warm standby in a second region of the same jurisdiction. Automatic failover in 155 s (ESTIMATE) against an RTO of 300 s [PDF p.17]. Every service of the decision path is tier 1.
- **Chaos** ([experiments](13-dr/chaos.md)): eight experiments with expected behaviour and detecting signals; three were run under load in k3s (pod loss, network partition, Redis loss).
- **Cost** ([cost model](11-infrastructure/cost-model.md), [workbook](11-infrastructure/cost-model.xlsx)): 827 formulas over labelled inputs, recalculated by LibreOffice and equal to an independent Python calculation. The largest uncertainty is the Neo4j licence (ASSUMED 60,000 USD a year per cell).

## 10. Migration from the monolith

[Migration](03-architecture/migration.md) (Day 2). Strangler Fig in six phases over about 40 weeks (ASSUMED). Shadow decisions come before any cut-over, because the 15-minute gap is the hole attackers use: in shadow, new alerts can already open cases while the monolith stays authoritative. Authority then moves by share of cards (1%, 5%, 25%, 50%, 100%), one market and channel at a time, chosen by a keyed hash so a card is never decided by both systems. Each step has an exit gate and a way back.

## 11. What the four case studies changed

| Case | Lesson | Where it is in the design |
|---|---|---|
| [Target 2013](14-case-studies/target.md) | Alerts ignored in the noise | Correlation into incidents, automatic paging and containment; 22,504 reports in a day become one incident (SIMULATED) |
| [Cosmos Bank 2018](14-case-studies/cosmos.md) | A bypassed switch approved withdrawals | Velocity keyed by card, SWIFT profile at 3 standard deviations, switch-to-core reconciliation within 30 s |
| [Netflix](14-case-studies/netflix.md) | Design for failure | Deadlines, circuit breakers, a fallback per service, chaos experiments |
| [Wirecard 2020](06-compliance/audit-service-design.md) | Records nobody could verify | Hash chain with external anchor, dual control on the audit store, regulator queries with proofs |

## 12. Answers by Board member

The five lenses of p.19, with the place each question is answered.

| Member | Question | Answer |
|---|---|---|
| CTO | Clean boundaries? | [Decomposition](03-architecture/service-decomposition.md), [ADR-002](adr/ADR-002-service-decomposition.md), architecture tests ([ADR-012](adr/ADR-012-ports-and-adapters.md)) |
| CTO | Technology choices? | ADRs 001, 005, 006, 011, 013, 016, 021 |
| CTO | 10 times the load? | [Kafka sizing](04-events/kafka-topology.md), [cost model](11-infrastructure/cost-model.md) at 1x, 3x and 10x |
| CTO | New technical debt? | [Migration](03-architecture/migration.md), expand-contract in [deployment](11-infrastructure/deployment.md) |
| CRO | All attack vectors? | [Rule catalogue](06-rules/rule-catalogue.md), [model report](07-ml/model-report.md) by pattern, [graph templates](08-graph/templates.md) |
| CRO | Unknown attacks? | Isolation forest, leave-one-pattern-out study in the [model report](07-ml/model-report.md), graph communities |
| CRO | Explainable to a regulator? | [Risk scoring](09-risk-scoring/risk-scoring-design.md): rules, SHAP values and graph signals in every decision; decisions can be recalculated |
| VP Engineering | Can 30 to 40 engineers run it? | [Team ownership](03-architecture/service-decomposition.md#5-team-ownership-assumption), [runbooks](12-observability/runbooks/README.md) |
| VP Engineering | Safe, reversible releases? | [CI/CD](11-infrastructure/cicd.md), [deployment](11-infrastructure/deployment.md), [ADR-028](adr/ADR-028-environments-and-releases.md) |
| Compliance | Every action logged immutably? | [Audit service](06-compliance/audit-service-design.md), [ADR-009](adr/ADR-009-audit-store-of-record-and-erasure.md) |
| Compliance | Card data protected? | [ADR-018](adr/ADR-018-card-data-boundary.md), [encryption](10-security/encryption.md), [PCI DSS mapping](10-security/pci-dss-mapping.md) |
| Compliance | RBI, PCI, GDPR reports and retention? | [Compliance by jurisdiction](10-security/compliance.md), [audit queries](06-compliance/audit-service-design.md) |
| CFO | Monthly cost, ROI, scaling? | [Cost model](11-infrastructure/cost-model.md): 121,806 USD a month, payback 1.5 to 2.8 months, cost per payment falls with volume |
| CFO | Build or buy? | Bought: managed Kafka, PostgreSQL, Redis, Neo4j Enterprise. Built: rules, scoring, guard ([ADR-011](adr/ADR-011-own-rule-evaluator.md), [ADR-021](adr/ADR-021-edge-proxy.md)) |

## 13. Risks, limits and what is not built

| Risk or limit | Consequence | Mitigation |
|---|---|---|
| Nothing runs in a cloud | Failover time, cross-region lag and costs are ESTIMATE | Game day before go-live ([failover runbook](13-dr/failover-runbook.md)); chaos experiments CH-03 to CH-05, CH-07, CH-08 specified |
| Detection results come from synthetic data | Real detection and false positive rates are unknown | Shadow phase of 8 weeks against the monolith's outcomes ([migration](03-architecture/migration.md)) |
| Labels arrive 30 to 90 days late | Model decay is seen late | Drift every hour, attack replay every 5 minutes ([ADR-024](adr/ADR-024-detection-rate-alert.md)) |
| Feature deadline of 10 ms | On one laptop CPU per pod about 43% of decisions had some rules undecided in the cluster test | Measure on production nodes; the decision stays correct but stricter |
| Neo4j licence | Largest line of the cost model, ASSUMED | Community edition without replica as a fallback, with a longer recovery ([ADR-016](adr/ADR-016-graph-database.md)) |
| Six services not coded | case-management, notification, analytics, customer-profile, reference-data, audit-compliance are specifications | Contracts, events, SLAs, fallbacks and manifests exist for all of them; the platform README lists what is missing |
| Image signing and admission | Designed, not built (cosign, Kyverno) | [CI/CD](11-infrastructure/cicd.md) |

## 14. Decisions

<!-- generated:adr-index -->
<!-- written by samples/assembly/assemble.py from configs/assembly/master.yaml and the files it names -->
| ADR | Decision | Day |
|---|---|---|
| [ADR-001](adr/ADR-001-implementation-language.md) | Implementation language and framework for core services | 1 |
| [ADR-002](adr/ADR-002-service-decomposition.md) | Twelve-service decomposition | 2 |
| [ADR-003](adr/ADR-003-diagram-tooling.md) | Mermaid for all architecture diagrams | 2 |
| [ADR-004](adr/ADR-004-critical-path-orchestration.md) | Who orchestrates the decision path | 3 |
| [ADR-005](adr/ADR-005-event-format-and-delivery.md) | Event format, registry and delivery semantics | 4 |
| [ADR-006](adr/ADR-006-edge-rest-via-grpc-transcoding.md) | External REST through gateway transcoding to gRPC | 5 |
| [ADR-007](adr/ADR-007-saga-orchestration-and-compensation.md) | Saga orchestration, compensation and pivot rules | 6 |
| [ADR-008](adr/ADR-008-stream-processing-for-read-models.md) | Kafka Streams for the CQRS read models | 6 |
| [ADR-009](adr/ADR-009-audit-store-of-record-and-erasure.md) | WORM segments as the audit store of record, tokens and a vault for erasure | 6 |
| [ADR-010](adr/ADR-010-velocity-counters-at-decision-time.md) | Velocity counters are recorded in feature-store during the decision | 7 |
| [ADR-011](adr/ADR-011-own-rule-evaluator.md) | A small evaluator of our own instead of a rule engine product | 7 |
| [ADR-012](adr/ADR-012-ports-and-adapters.md) | Ports and adapters inside each service | 7 |
| [ADR-013](adr/ADR-013-inference-engine.md) | ONNX Runtime inside the Java service | 8 |
| [ADR-014](adr/ADR-014-ensemble-and-explanation.md) | Ensemble of models, and SHAP on the decision path | 8 |
| [ADR-015](adr/ADR-015-score-aggregation-and-fallback-limits.md) | Bayesian aggregation, and stricter limits during a failure | 8 |
| [ADR-016](adr/ADR-016-graph-database.md) | Neo4j as graph database | 9 |
| [ADR-017](adr/ADR-017-asynchronous-graph-update.md) | The graph is updated asynchronously | 9 |
| [ADR-018](adr/ADR-018-card-data-boundary.md) | Card numbers end in transaction-ingestion | 10 |
| [ADR-019](adr/ADR-019-one-cell-per-jurisdiction.md) | One cell per jurisdiction | 10 |
| [ADR-020](adr/ADR-020-mesh-and-keys.md) | Istio with sidecars, Vault Community, one source for all policies | 10 |
| [ADR-021](adr/ADR-021-edge-proxy.md) | Envoy at the edge, with a small decision process next to it | 11 |
| [ADR-022](adr/ADR-022-rate-limiting.md) | Sliding window in one Redis script, with a local share when Redis is slow | 11 |
| [ADR-023](adr/ADR-023-alert-routing.md) | Alertmanager routes, PagerDuty escalates | 12 |
| [ADR-024](adr/ADR-024-detection-rate-alert.md) | Two alerts for the detection rate: a replay now, the truth later | 12 |
| [ADR-025](adr/ADR-025-tail-sampling.md) | Every span is recorded; the Collector keeps whole traces after the decision | 13 |
| [ADR-026](adr/ADR-026-log-standard.md) | One log format written by the service, masked twice | 13 |
| [ADR-027](adr/ADR-027-images.md) | Images under 100 MB compressed: a jlink runtime, trimmed jars and distroless | 14 |
| [ADR-028](adr/ADR-028-environments-and-releases.md) | Environments are clusters with the same names; Argo CD deploys, Argo Rollouts releases | 14 |
| [ADR-029](adr/ADR-029-failover-and-error-budget.md) | Warm standby per cell, automatic failover for tier 1, and a failover counts against the error budget | 14 |
<!-- /generated:adr-index -->

## 15. Deliverables by day

<!-- generated:day-map -->
<!-- written by samples/assembly/assemble.py from configs/assembly/master.yaml and the files it names -->
| Day | Topic | Brief | Documents |
|---|---|---|---|
| 1 | Domain immersion and monolith analysis | pp.2-4, 18-19, 27-28 | [Domain glossary (Day 1)](01-domain/glossary.md), [Legacy monolith analysis (Day 1)](01-domain/monolith-analysis.md), [Event Storming, AS-IS monolith (Day 1)](../diagrams/event-storming/day01-as-is.md) |
| 2 | Service decomposition | pp.4-5, 28-29 | [Bounded contexts (Day 2)](03-architecture/bounded-contexts.md), [Service decomposition (Day 2)](03-architecture/service-decomposition.md), [Migration from the monolith (Strangler Fig)](03-architecture/migration.md), [DDD context map](../diagrams/ddd/context-map.md), [C4 Level 1: System Context](../diagrams/c4/c4-l1-system-context.md) |
| 3 | C4 diagrams, SLAs and persistence | pp.5-6, 29 | [C4 Level 2: Container diagram](../diagrams/c4/c4-l2-container.md), [C4 Level 3: transaction-ingestion](../diagrams/c4/c4-l3-transaction-ingestion.md), [C4 Level 3: rule-engine](../diagrams/c4/c4-l3-rule-engine.md), [C4 Level 3: anomaly-detection](../diagrams/c4/c4-l3-anomaly-detection.md), [C4 Level 3: graph-analysis](../diagrams/c4/c4-l3-graph-analysis.md), [C4 Level 3: risk-scoring](../diagrams/c4/c4-l3-risk-scoring.md), [Service SLA specification (Day 3)](03-architecture/sla.md), [Decision-path latency budget (Day 3)](03-architecture/latency-budget.md), [Polyglot persistence (Day 3)](03-architecture/persistence.md) |
| 4 | Kafka design | pp.6-7, 30 | [Kafka topic topology (Day 4)](04-events/kafka-topology.md), [Event schemas (Day 4)](04-events/event-schemas.md), [Schema Registry and schema evolution (Day 4)](04-events/schema-registry.md), [Dead-letter queue strategy (Day 4)](04-events/dlq-strategy.md) |
| 5 | API contracts | pp.6, 30 | [gRPC contracts (Day 5)](05-apis/grpc-contracts.md), [Gateway routing and request transformation (Day 5)](05-apis/gateway-routing.md), [Contact resolution (internal)](05-apis/contact-resolution.md) |
| 6 | Event-driven architecture, sagas, read models and audit | pp.7-8, 26, 31 | [Event catalogue (generated)](04-events/event-catalogue.md), [Sagas (generated)](04-events/sagas.md), [CQRS read models (generated)](04-events/cqrs-read-models.md), [Consistency register (generated)](04-events/consistency-register.md), [Audit and Compliance service (generated)](06-compliance/audit-service-design.md), [16 files in diagrams/event-storming/](../diagrams/event-storming/00-overview.md), [13 files in diagrams/sequence/](../diagrams/sequence/saga-01-FraudInvestigationSaga-state-machine.md), [RM-CASE-BACKLOG: topology](../diagrams/cqrs/RM-CASE-BACKLOG.md), [RM-CASE-TIMELINE: topology](../diagrams/cqrs/RM-CASE-TIMELINE.md), [RM-FRAUD-STATS: topology](../diagrams/cqrs/RM-FRAUD-STATS.md), [RM-GEO-HEATMAP: topology](../diagrams/cqrs/RM-GEO-HEATMAP.md), [RM-MODEL-PERFORMANCE: topology](../diagrams/cqrs/RM-MODEL-PERFORMANCE.md), [RM-RULE-EFFECTIVENESS: topology](../diagrams/cqrs/RM-RULE-EFFECTIVENESS.md), [Audit service: storage architecture](../diagrams/audit/01-architecture.md), [Audit service: hash chain and Merkle segments](../diagrams/audit/02-hash-chain-structure.md), [Audit service: dual authorisation of maintenance](../diagrams/audit/03-dual-authorisation.md) |
| 7 | Rule engine design and the Cosmos Bank case | pp.9, 24, 32 | [Rule engine design (Day 7)](06-rules/rule-engine-design.md), [Rule catalogue (generated)](06-rules/rule-catalogue.md), [Rule lifecycle and versions](06-rules/lifecycle-and-versions.md), [Rule simulation](06-rules/simulation.md), [Backtest report (generated)](06-rules/backtest-report.md), [Shadow mode and A/B comparison](06-rules/shadow-mode.md), [Rule monitoring (generated)](06-rules/monitoring.md), [Rule lifecycle](../diagrams/rules/lifecycle.md), [Case study C2: Cosmos Bank, 2018 [PDF p.24]](14-case-studies/cosmos.md) |
| 8 | ML architecture, risk scoring, fallbacks and the Netflix case | pp.10, 12-13, 25, 33 | [Model serving](07-ml/serving.md), [Model registry and deployment pipeline](07-ml/registry.md), [Feature store](07-ml/feature-store.md), [Model features (generated)](07-ml/feature-list.md), [Model monitoring](07-ml/monitoring.md), [Champion and challenger](07-ml/champion-challenger.md), [Model report (generated)](07-ml/model-report.md), [From signals to a decision](../diagrams/ml/decision.md), [Feature store data flow](../diagrams/ml/feature-store.md), [Model pipeline, monitoring and retraining](../diagrams/ml/pipeline.md), [Model serving](../diagrams/ml/serving.md), [Risk scoring and explanation](09-risk-scoring/risk-scoring-design.md), [Decision study (generated)](09-risk-scoring/decision-study.md), [Fallback of every service (generated)](14-case-studies/fallbacks.md), [Case: resilience patterns of Netflix](14-case-studies/netflix.md) |
| 9 | Graph analysis | pp.11, 33-34 | [Graph analysis design](08-graph/graph-design.md), [Graph schema (generated)](08-graph/schema.md), [Cypher queries with results (generated)](08-graph/queries.md), [Fraud topology templates](08-graph/templates.md), [Graph synchronisation](08-graph/sync.md), [Graph pruning and maintenance](08-graph/maintenance.md), [Graph study (generated)](08-graph/graph-study.md), [Graph latency (generated)](08-graph/graph-latency.md), [Fraud graph: nodes and edges](../diagrams/graph/schema.md), [Fraud graph: synchronisation](../diagrams/graph/sync.md), [Fraud graph: topology templates](../diagrams/graph/templates.md) |
| 10 | Security design | pp.13-14, 35 | [Service mesh](10-security/service-mesh.md), [Service communication matrix](10-security/comm-matrix.md), [Encryption strategy](10-security/encryption.md), [Key management with Vault](10-security/vault.md), [Key register](10-security/key-register.md), [PCI DSS mapping](10-security/pci-dss-mapping.md), [Compliance by jurisdiction](10-security/compliance.md), [Test of the policies in a cluster](10-security/mesh-test-report.md), [Zones and connections](../diagrams/security/01-zones.md), [Card data flow](../diagrams/security/02-card-data-flow.md) |
| 11 | API gateway | pp.14-15, 35 | [API gateway](05-apis/gateway-design.md), [Rate limiting policy](05-apis/rate-limiting.md), [Authentication and authorisation (Day 5)](05-apis/auth.md), [Gateway reference](05-apis/gateway-reference.md), [Test of the gateway](05-apis/gateway-test-report.md), [Authentication of a machine client](../diagrams/security/03-auth-machine.md), [Authentication of a person](../diagrams/security/04-auth-person.md), [Authentication with a legacy API key](../diagrams/security/05-auth-api-key.md), [Decisions at the gateway](../diagrams/security/06-gateway-decisions.md) |
| 12 | Monitoring, alerting and the Target case | pp.15, 22-23, 35 | [Monitoring design](12-observability/monitoring-design.md), [Alerting](12-observability/alerting.md), [Alert catalogue](12-observability/alerts.md), [Dashboards](12-observability/dashboards.md), [Metric catalogue](12-observability/metrics.md), [Alerting test](12-observability/alerting-test-report.md), [Alert path](../diagrams/observability/alert-path.md), [Target case: from a malware report to a blocked terminal](../diagrams/observability/target-correlation.md), [Case study C1: Target, 2013 [PDF pp.22-23]](14-case-studies/target.md), [52 files in docs/12-observability/runbooks/](12-observability/runbooks/README.md) |
| 13 | Logging, tracing and SLAs | pp.15, 36 | [Logging standard](12-observability/logging.md), [Distributed tracing](12-observability/tracing.md), [SLA specification](12-observability/sla.md), [Trace path](../diagrams/observability/trace-path.md) |
| 14 | CI/CD, deployment, disaster recovery and cost | pp.16-17, 36 | [CI/CD pipeline](11-infrastructure/cicd.md), [Container images](11-infrastructure/images.md), [Deployment on Kubernetes](11-infrastructure/deployment.md), [Cost model](11-infrastructure/cost-model.md), [Disaster recovery plan](13-dr/dr-plan.md), [Failover runbook: region of a cell](13-dr/failover-runbook.md), [Chaos experiments](13-dr/chaos.md), [Deployment topology](../diagrams/deployment/01-topology.md), [Pipeline of a service](../diagrams/deployment/02-pipeline.md), [Failover of a region](../diagrams/deployment/03-failover.md) |
| 1-15 | Architecture decision records | p.41 | [29 files in docs/adr/](adr/ADR-001-implementation-language.md) |
| 1-15 | Requirements, inconsistencies and AI use | pp.36-41 | [Requirements Traceability Matrix v0.1](02-requirements/REQUIREMENTS_TRACEABILITY.md), [15-day checklist v0.1](02-requirements/DAY_CHECKLIST.md), [PDF inconsistency log v0.1](02-requirements/PDF_INCONSISTENCY_LOG.md), [AI usage acknowledgement](AI_USAGE.md) |
| 1-15 | Daily logs | pp.28, 40 | [15 files in daily-commits/](../daily-commits/day01.md) |
<!-- /generated:day-map -->

The brief's own errors are in [ERROR_DETECTION](ERROR_DETECTION.md); the self-review against the 1000-point rubric is in [RUBRIC_SELF_REVIEW](RUBRIC_SELF_REVIEW.md); the [traceability matrix](02-requirements/REQUIREMENTS_TRACEABILITY.md) maps every requirement of the brief to its place. AI use is recorded in [AI_USAGE](AI_USAGE.md).
