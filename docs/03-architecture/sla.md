# Service SLA specification (Day 3)

Sources: pp.6, 12, 15, 29. Labels: [PDF], TARGET, ESTIMATE, ASSUMED. Latencies in ms, as seen by the caller, from docs/03-architecture/latency-budget.md.

## 1. Sizing assumptions

| Item                 | Value                       | Basis                                                                                     |
| -------------------- | --------------------------- | ----------------------------------------------------------------------------------------- |
| Average load         | 28 TPS (2,400,000 / 86,400) | [PDF p.18]                                                                                |
| Design peak          | 3,000 TPS                   | ASSUMED: about 10x peak-to-average times 10x growth (the Board asks about 10x load, p.19) |
| Gateway global limit | 50,000 TPS                  | [PDF p.15], a protection ceiling, not a sizing basis                                      |

Derived load per service at the design peak: ingestion 3,000 requests/s; risk-scoring 3,000; each engine 3,000; feature-store 6,000 (called by two engines per decision); customer-profile 3,000 (before cache hits); Kafka 3,000 messages/s on the transaction topics. Alert volume to case-management is ASSUMED at 1% of transactions, about 30 per second at peak.

In-flight requests by Little's law (rate x p50 latency), a starting point for pool sizes: ingestion 63, risk-scoring 42, rule-engine 18, anomaly-detection 18, graph-analysis 24, feature-store 12.

## 2. SLA table

| Service                                 | Latency p50 / p95 / p99                                                                           | Availability                         | Peak throughput             | Hard dependencies            | Soft dependencies (fallback)                   |
| --------------------------------------- | ------------------------------------------------------------------------------------------------- | ------------------------------------ | --------------------------- | ---------------------------- | ---------------------------------------------- |
| transaction-ingestion (decision path X) | 21 / 50 / 69 target; ceiling p99 100, end to end p99 200 [PDF]                                    | 99.99% [PDF]                         | 3,000 TPS                   | its PostgreSQL, risk-scoring | customer-profile, device-risk provider         |
| risk-scoring ComputeScore               | 14 / 35 / 48                                                                                      | 99.99%                               | 3,000 TPS                   | its PostgreSQL               | rule-engine, anomaly-detection, graph-analysis |
| rule-engine Evaluate                    | 6 / 14 / 20, deadline 30                                                                          | 99.95%                               | 3,000 TPS                   | its rule cache               | feature-store                                  |
| anomaly-detection Score                 | 6 / 13 / 18, deadline 25; inference under 10 [PDF]                                                | 99.95%                               | 3,000 TPS                   | loaded model                 | feature-store                                  |
| graph-analysis AnalyseRelationships     | 8 / 18 / 25, deadline 35; ceiling 50 [PDF]                                                        | 99.9% with fallback                  | 3,000 lookups/s             | Neo4j read path              | none                                           |
| feature-store GetFeatures               | 2 / 4 / 5                                                                                         | 99.95%                               | 6,000 reads/s               | Redis                        | offline defaults                               |
| customer-profile GetProfile             | 3 / 6 / 8                                                                                         | 99.95%                               | 3,000 TPS                   | its PostgreSQL, cache        | none                                           |
| reference-data                          | Lookups served from consumer caches; admin API 50 / 100 / 200 (ASSUMED)                           | 99.9%                                | low                         | its PostgreSQL               | consumers keep last-known version              |
| case-management                         | API 50 / 150 / 300 (ASSUMED)                                                                      | 99.9% [PDF]                          | about 30 events/s           | its PostgreSQL               | issuer card system (circuit breaker)           |
| notification                            | Request to provider handoff p95 2 s (ASSUMED); step-up delivery inside 5 s [PDF p.12]             | 99.9%                                | bursty                      | providers                    | alternative channel                            |
| audit-compliance                        | Event to chain entry p99 5 s (ASSUMED); queries p99 1 s (ASSUMED)                                 | 99.9%, no event loss (durable queue) | every service event         | its store                    | none                                           |
| analytics                               | Freshness: statistics within a few seconds [PDF p.7]; geographic heat map every minute [PDF p.31] | 99.9% [PDF]                          | about 3,000 events/s ingest | TimescaleDB                  | none                                           |

Why not 99.99% everywhere: the hard serial chain of the decision path is gateway, ingestion, risk-scoring and their two databases (five components). For 99.99% overall each needs about 99.998% (0.99998^5 is about 0.9999). That is about 10.5 minutes of downtime per year each and needs multi-zone redundancy and fast failover. The engines, feature-store and profile have fallbacks, so their failure degrades accuracy instead of stopping decisions. The 99.99% figure is a TARGET [PDF p.15]; the architecture gives a route to it but this document does not prove it.

## 3. Additional indicators

| SLI                                                                         | Target                                                                              | Basis                                                                                      |
| --------------------------------------------------------------------------- | ----------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ |
| Full-signal decision ratio (decisions with rules, ML and graph all present) | At least 99.5%                                                                      | TARGET; simulation at 1x tails gives about 99.7% from deadlines alone, outages come on top |
| Detection rate                                                              | Above 95% on confirmed fraud, measured with the 30-90 day label lag [PDF pp.15, 33] | [PDF]                                                                                      |
| False positive rate                                                         | Below 0.5% [PDF p.15]                                                               | [PDF]                                                                                      |
| Kafka consumer lag                                                          | Below 1,000 messages per partition [PDF p.15]                                       | [PDF]                                                                                      |
| 5xx error rate per service                                                  | Below 0.1% [PDF p.15]                                                               | [PDF]                                                                                      |

## 4. Error budget policy (per 30 days)

| Availability | Budget per 30 days |
| ------------ | ------------------ |
| 99.99%       | 4.3 minutes        |
| 99.95%       | 21.6 minutes       |
| 99.9%        | 43.2 minutes       |

| Budget consumed | Action (per service)                                                                                          |
| --------------- | ------------------------------------------------------------------------------------------------------------- |
| Below 50%       | Normal releases                                                                                               |
| 50% to 100%     | Canary-only releases; reliability work first                                                                  |
| Above 100%      | Deployment freeze except rollbacks and reliability fixes, until the 30-day window recovers [PDF p.29 example] |

Observation: one Tier 1 failover at the full 5-minute RTO [PDF p.17] would exceed the 4.3-minute monthly budget of 99.99%. Failovers must normally finish faster than the RTO, or the budget must be assessed over a longer window. Decided on Day 14: a failover counts against the budget, takes 155 s (ESTIMATE, about 2.6 minutes) and moves releases to canary only ([ADR-029](../adr/ADR-029-failover-and-error-budget.md)).
