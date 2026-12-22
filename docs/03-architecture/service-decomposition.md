# Service decomposition (Day 2)

Sources: pp.3-5, 28. Count: 12 services (brief range 8-12). Technology follows ADR-001.

## 1. Decomposition table

| #   | Service               | Bounded context       | Primary responsibility                                                | Technology                                                          | Data store (schema summary)                                            | Owning team              |
| --- | --------------------- | --------------------- | --------------------------------------------------------------------- | ------------------------------------------------------------------- | ---------------------------------------------------------------------- | ------------------------ |
| 1   | transaction-ingestion | Transaction Ingestion | Receive, validate, normalise, enrich, publish; entry to decision path | Java, Spring Boot                                                   | PostgreSQL: transactions, idempotency_keys, outbox                     | Intake                   |
| 2   | rule-engine           | Fraud Analysis        | Evaluate rules; rule lifecycle and versions                           | Java, Spring Boot, in-memory rule cache                             | PostgreSQL: rules, rule_versions, approvals, rule_stats                | Rules                    |
| 3   | anomaly-detection     | Fraud Analysis        | Serve ML models; explanations; drift monitoring                       | Java, Spring Boot, ONNX Runtime; Python for training             | Model registry plus object storage                                     | ML                       |
| 4   | graph-analysis        | Fraud Analysis        | Fraud graph, relationship signals, topology matches                   | Java, Spring Boot, Neo4j driver                                     | Neo4j: 9 node types, relationship types                                | Graph                    |
| 5   | risk-scoring          | Risk Scoring          | Aggregate signals, thresholds, explanation, decision                  | Java, Spring Boot                                                   | PostgreSQL: threshold_configs, weight_configs, decisions, explanations | Decisioning              |
| 6   | feature-store         | Customer Profile      | Batch and real-time features; online serving                          | Java, Spring Boot, Kafka Streams                                    | Redis (online); PostgreSQL (offline)                                   | ML                       |
| 7   | customer-profile      | Customer Profile      | Behavioural profile system of record                                  | Java, Spring Boot                                                   | PostgreSQL: profiles, devices, locations                               | Intake                   |
| 8   | reference-data        | Reference Data        | MCC, BIN, country risk, watchlists, FX, calendars                     | Java, Spring Boot                                                   | PostgreSQL: reference_lists, versions, watchlist_entries               | Rules                    |
| 9   | case-management       | Case Management       | Cases, assignment, sagas, card and chargeback adapters                | Java, Spring Boot                                                   | PostgreSQL: cases, assignments, notes, saga_state, outbox              | Cases                    |
| 10  | notification          | Notification          | Multi-channel delivery, templates, retries                            | Java, Spring Boot                                                   | PostgreSQL: templates, deliveries                                      | Cases                    |
| 11  | audit-compliance      | Audit and Compliance  | Immutable audit trail, regulatory reporting                           | Java, Spring Boot                                                   | Append-only hash-chained store plus WORM archive                       | Compliance and Analytics |
| 12  | analytics             | Operational Analytics | CQRS read models and dashboard API                                    | Java, Spring Boot, Kafka Streams                                    | TimescaleDB: materialised views                                        | Compliance and Analytics |

Not counted as services (infrastructure containers): API gateway (Envoy and its decision process gateway-guard, one pod, no own data), service mesh, Kafka and Schema Registry, Redis, Neo4j, TimescaleDB, Elasticsearch, monitoring stack, Vault. Front-ends (Case Management UI, Analytics Dashboard, Rule Management Console) are separate containers.

## 2. Heuristics applied (p.28)

| Heuristic                           | How applied                                                                                                                |
| ----------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| One business capability per service | Each row above has a single capability; Fraud Analysis is one context with three capabilities                              |
| Data ownership                      | Every service owns its store; contexts talk through APIs or events only (p.5)                                              |
| Team of 3-5                         | See section 5                                                                                                              |
| Change frequency                    | Rules, reference data and thresholds change independently of detection code, so they sit in separate services or config    |
| Scaling profile                     | Rule evaluation (CPU), inference (model), graph (database), feature reads (critical path) and notification (bursty) differ |
| Failure isolation                   | Graph, notification, card system and third-party enrichment failures must not stop ingestion or decisions                  |

## 3. Boundary decisions and trade-offs

| ID  | Decision                                             | Alternative                               | Why                                                                              | Cost                                                                                           | Measure                                             |
| --- | ---------------------------------------------------- | ----------------------------------------- | -------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------- | --------------------------------------------------- |
| BD1 | Split rule-engine, anomaly-detection, graph-analysis | One fraud-analysis service                | Different compute profiles (p.3), failure isolation (p.28)                       | Three hops on the critical path                                                                | Per-hop latency in the Day 3 budget                 |
| BD2 | risk-scoring separate from the engines               | Aggregate inside rule-engine              | Policy thresholds per market and product change on a different cadence and owner | One extra hop                                                                                  | Hop latency                                         |
| BD3 | feature-store separate from customer-profile         | Merge                                     | Critical-path reads versus profile CRUD; different stores                        | Duplication risk between profile and features                                                  | One-way dependency; ownership rule in contexts doc  |
| BD4 | reference-data separate, consumers cache             | Embed lists in each service               | Controlled, audited list changes by non-developers                               | Staleness window                                                                               | Maximum staleness in the Day 6 consistency register |
| BD5 | Card Management is a module in case-management       | Dedicated card-management service         | Commands to the issuer's system of record; no own logic or data                  | Case Management depends on the card system; mitigated by circuit breaker, idempotency, retries | Revisit if card logic grows                         |
| BD6 | Saga orchestrator inside case-management             | Dedicated orchestrator or workflow engine | The sagas belong to the case workflow; a new service adds count, not a boundary  | Extra state in case-management; mitigated by saga state table and outbox                       | Saga completion and compensation tests              |
| BD7 | analytics separate (CQRS)                            | Query operational databases               | Analytics must not touch the transaction path (p.7)                              | Dashboards eventually consistent                                                               | Staleness per view (Day 6)                          |
| BD8 | audit-compliance separate                            | Module of another service                 | Immutability, dual authorisation (p.26), different retention and access          | Every service must emit audit events                                                           | Hash chain verification                             |
| BD9 | notification separate                                | Module of case-management                 | Bursty load; provider failures isolated                                          | One more small service                                                                         | Delivery success rate                               |

## 4. Dependency check

Synchronous calls (tentative until Day 3):

- transaction-ingestion calls customer-profile and risk-scoring
- risk-scoring calls rule-engine, anomaly-detection, graph-analysis
- rule-engine and anomaly-detection call feature-store
- case-management calls the issuer card system (external)

No synchronous cycle exists. Longest chain: ingestion, risk-scoring, rule-engine, feature-store (depth 4). If Day 3 moves orchestration to ingestion, the graph stays acyclic.

Event flows: ingestion to graph-analysis, feature-store, customer-profile; risk-scoring to case-management, notification, analytics; all services to audit-compliance; reference-data to ingestion, engines, risk-scoring.

Intentional feedback loop: customer-profile consumes risk_decision_made, and ingestion reads the profile synchronously. This is not a runtime cycle because the async hop decouples them. Its stale-profile window goes in the Day 6 consistency register.

## 5. Team ownership (assumption)

| Team                     | Services                                             | Size |
| ------------------------ | ---------------------------------------------------- | ---- |
| Intake                   | transaction-ingestion, customer-profile              | 4    |
| Rules                    | rule-engine, reference-data, Rule Management Console | 4    |
| ML                       | anomaly-detection, feature-store                     | 5    |
| Graph                    | graph-analysis                                       | 3    |
| Decisioning              | risk-scoring                                         | 3    |
| Cases                    | case-management, notification, Case Management UI    | 4    |
| Compliance and Analytics | audit-compliance, analytics, Analytics Dashboard     | 4    |
| Platform                 | gateway, mesh, Kafka, observability, CI/CD           | 4    |

Total 31 engineers, within the 30-40 range the VP of Engineering lens assumes (p.19). Some teams own two services, so "each service can be owned by a team of 3-5" (p.28) is met by capacity, not one team per service.

## 6. Deviations from and gaps in the brief

- The brief names services outside its eight contexts: Card Management (p.7), Feature Store (p.31), Analytics and Reporting and Admin tools (p.17). Mapping: Card Management becomes a module (BD5); Feature Store and Analytics are services; Reporting is part of audit-compliance; Admin tools are the front-ends.
- At 12 services the upper bound is reached. Adding any service means merging another.
- The brief's Tier 1 list (p.17) omits services on the critical path. Day 14 puts every service that answers on the decision path into tier 1 ([dr-plan.md](../13-dr/dr-plan.md), [ADR-029](../adr/ADR-029-failover-and-error-budget.md)).

## 7. Open items

- Critical-path orchestration owner (Day 3, Day 5).
- Closed on Day 7: rule-engine keeps no counters; feature-store owns every window ([ADR-010](../adr/ADR-010-velocity-counters-at-decision-time.md)).
- Whether reference-data exposes gRPC, REST or both (Day 5).
