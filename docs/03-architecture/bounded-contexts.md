# Bounded contexts (Day 2)

Sources: A1.2 (pp.4-5), Day 2 (p.28). Event names are logical; Kafka topic names are fixed on Day 4.
Labels: [PDF] from the brief, [ENH] my addition.

## Context list

| #   | Context               | Type                   | Services                                       | Basis                                             |
| --- | --------------------- | ---------------------- | ---------------------------------------------- | ------------------------------------------------- |
| 1   | Transaction Ingestion | Core                   | transaction-ingestion                          | [PDF p.4]                                         |
| 2   | Fraud Analysis        | Core                   | rule-engine, anomaly-detection, graph-analysis | [PDF p.4]                                         |
| 3   | Risk Scoring          | Core                   | risk-scoring                                   | [PDF p.4]                                         |
| 4   | Case Management       | Supporting             | case-management                                | [PDF p.4]                                         |
| 5   | Notification          | Supporting             | notification                                   | [PDF p.4]                                         |
| 6   | Audit and Compliance  | Supporting, regulatory | audit-compliance                               | [PDF p.4]                                         |
| 7   | Customer Profile      | Supporting             | customer-profile, feature-store                | [PDF p.5]                                         |
| 8   | Reference Data        | Supporting             | reference-data                                 | [PDF p.5]                                         |
| 9   | Operational Analytics | Supporting             | analytics                                      | [ENH] CQRS read side and dashboard API (pp.7, 31) |

## 1. Transaction Ingestion

- Language: transaction, channel, normalised transaction, enrichment.
- Responsibilities: accept transactions from POS, e-commerce, mobile wallet, ATM and UPI; protocol translation; validation; normalisation; enrichment with profile, device fingerprint and IP geolocation; idempotent acceptance; publish events. Anti-corruption layer toward the legacy monolith during migration.
- Owned data: normalised transactions, idempotency keys, outbox.
- Exposed API: REST `POST /api/v1/transactions` via the gateway.
- Calls (sync): customer-profile `GetProfile`; decision path entry (orchestration owner decided Day 3).
- Consumes: reference_data_updated.
- Publishes: transaction_received, transaction_enriched, transaction_rejected.

## 2. Fraud Analysis

Language: signal, rule, score, relationship. One context, three services.

**rule-engine**

- Responsibilities: evaluate configured rules (priority, short-circuit, chaining); rule lifecycle, versioning, simulation, shadow mode.
- Owned data: rule definitions, versions, approvals, rule statistics.
- Exposed API: gRPC `RuleEngineService.Evaluate`; REST `GET/POST /api/v1/rules`.
- Consumes: reference_data_updated, transaction_enriched (shadow evaluation).
- Publishes: rule_evaluated, rule_version_activated.

**anomaly-detection**

- Responsibilities: serve ML models, return anomaly score with feature contributions; model registry integration; drift and performance monitoring.
- Owned data: model artefacts and metadata (registry and object storage).
- Exposed API: gRPC `AnomalyDetectionService.Score`.
- Calls (sync): feature-store `GetFeatures`.
- Publishes: ml_scored, model_deployed.

**graph-analysis**

- Responsibilities: maintain the fraud graph; relationship signals; topology template matching; community and centrality analysis on a read replica.
- Owned data: Neo4j graph (cards, accounts, customers, devices, IPs, phones, emails, addresses, merchants).
- Exposed API: gRPC `GraphAnalysisService.AnalyseRelationships`.
- Consumes: transaction_enriched, customer_profile_updated (phones, emails, home addresses), case_resolved and chargeback_outcome_received (confirmed fraud marks nodes).
- Publishes: graph_signals_computed.

## 3. Risk Scoring

- Language: score, band, threshold, decision, explanation.
- Responsibilities: aggregate engine signals into a 0-1000 score (weighted linear, maximum, Bayesian; configurable); thresholds per market, channel and card product; explanation; fallback when an engine is degraded; publish decisions.
- Owned data: threshold and weight configuration, decision records, explanations.
- Exposed API: gRPC `RiskScoringService.ComputeScore`; REST `GET /api/v1/transactions/{id}/risk-score`.
- Calls (sync, tentative): rule-engine, anomaly-detection, graph-analysis.
- Consumes: reference_data_updated.
- Publishes: risk_decision_made, fraud_alert_raised.

## 4. Case Management

- Language: case, assignment, investigation, disposition.
- Responsibilities: case lifecycle; assignment (round-robin, skill-based, priority); investigation tools; decision workflow; orchestrates the Fraud Investigation and Card Blocking sagas; adapters (anti-corruption layer) to the issuer card system and chargeback systems.
- Owned data: cases, assignments, notes, saga state, outbox.
- Exposed API: REST `GET /api/v1/cases`, `PUT /api/v1/cases/{id}/decision`.
- Consumes: fraud_alert_raised, risk_decision_made (review band).
- Publishes: case_created, case_assigned, case_resolved, card_action_requested, notification_requested, chargeback_initiated.

## 5. Notification

- Language: notification, channel, template, delivery.
- Responsibilities: SMS, email, push and in-app to cardholders; webhook and email to merchants; Slack and PagerDuty to internal teams; localised templates (Hindi, English, Marathi, Tamil); delivery tracking and retries.
- Owned data: templates, delivery records.
- Exposed API: none required; template admin API optional (Day 5).
- Consumes: notification_requested (conformist to the event schema [PDF p.5]).
- Publishes: notification_sent, notification_failed.

## 6. Audit and Compliance

- Language: audit entry, hash chain, retention, regulatory report.
- Responsibilities: immutable hash-chained audit trail; regulatory reporting (RBI, PCI DSS evidence, STR); retention and pseudonymisation per jurisdiction; regulator query endpoints; dual authorisation for maintenance.
- Owned data: audit entries, chain hashes, retention schedule.
- Exposed API: REST regulatory query endpoints (Day 5; not in the p.31 minimum list).
- Consumes: audit_event_recorded from every service.
- Publishes: audit_integrity_alert.

## 7. Customer Profile

**customer-profile** (system of record)

- Language: profile, behavioural summary, device inventory.
- Responsibilities: typical amounts, preferred merchants, usual hours, home and work location, device inventory, communication preferences; incremental updates.
- Owned data: customer profiles.
- Exposed API: gRPC `CustomerProfileService.GetProfile`, `UpdateProfile`.
- Consumes: risk_decision_made, case_resolved.
- Publishes: customer_profile_updated.

**feature-store** (derived, serving)

- Language: feature, window, freshness, TTL.
- Responsibilities: batch tier (daily) and real-time tier (stream-computed, TTL); online serving for rules and ML.
- Owned data: feature definitions, offline feature tables, online keys.
- Exposed API: gRPC `FeatureStoreService.GetFeatures`.
- Consumes: transaction_enriched, customer_profile_updated.
- Ownership rule: the profile is the source of record, features are derived, and the dependency is one-way (profile to features).

## 8. Reference Data

- Language: reference list, version, watchlist.
- Responsibilities: MCC, BIN, geolocation mappings, country risk, FX rates, holiday calendars, watchlists; versioned changes published as events; consumers cache locally.
- Owned data: all reference lists and versions.
- Exposed API: lookup and admin API (Day 5, [ENH]; not in the p.31 gRPC list).
- Publishes: reference_data_updated.

## 9. Operational Analytics

- Language: metric, materialised view.
- Responsibilities: five CQRS read models (fraud statistics, geographic heat map, rule effectiveness, model performance, case backlog); dashboard API; no write access to operational data.
- Owned data: materialised views.
- Exposed API: REST `GET /api/v1/dashboard/metrics`.
- Consumes: risk_decision_made, rule_evaluated, ml_scored, case_created, case_resolved.

## Context relationships

| Upstream                                      | Downstream                              | Pattern               | Contract                                                    |
| --------------------------------------------- | --------------------------------------- | --------------------- | ----------------------------------------------------------- |
| Reference Data                                | Ingestion, Fraud Analysis, Risk Scoring | Customer-Supplier     | reference_data_updated                                      |
| Customer Profile                              | Ingestion                               | Customer-Supplier     | `GetProfile`                                                |
| Ingestion                                     | Fraud Analysis, Customer Profile        | Customer-Supplier     | transaction_enriched                                        |
| Fraud Analysis                                | Risk Scoring                            | Customer-Supplier     | engine RPCs                                                 |
| Risk Scoring                                  | Case Management                         | Customer-Supplier     | fraud_alert_raised                                          |
| Risk Scoring                                  | Notification                            | Conformist            | risk decision event schema                                  |
| Case Management                               | Notification                            | Customer-Supplier     | notification_requested                                      |
| Risk Scoring, Case Management, Fraud Analysis | Operational Analytics                   | Conformist            | published events                                            |
| Legacy monolith                               | Ingestion                               | Anti-corruption layer | adapter                                                     |
| Issuer card system                            | Case Management                         | Anti-corruption layer | adapter                                                     |
| All contexts                                  | Audit and Compliance                    | Shared Kernel         | audit event envelope, transaction_id, card_hash, risk enums |
