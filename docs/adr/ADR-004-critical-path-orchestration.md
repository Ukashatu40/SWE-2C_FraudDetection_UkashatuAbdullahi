# ADR-004: Who orchestrates the decision path

- Status: Accepted (Day 3). Confirmed on Day 5: the protos match this call graph
- Date: 2026-11-29
- Source: [PDF] p.6 critical path over gRPC within 100 ms p99; p.25 fallback behaviour. [ENH] the choice below.

## Context

The brief says gRPC calls between Rule Engine, Anomaly Detection and Risk Scoring must finish within 100 ms at p99 (p.6). It does not say which service calls which. It also requires fallbacks when an engine is down (p.25): rules-only scoring with a stricter approval threshold, or proceeding without graph signals with an added score margin.

## Options considered

| Option                                                                                  | For                                                                                               | Against                                                                                                           |
| --------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- |
| a. transaction-ingestion fans out to engines, then calls risk-scoring with the signals  | Risk Scoring stays a pure aggregator                                                              | Ingestion takes on risk policy (deadlines, fallbacks, safety margins), mixing channel concerns with risk concerns |
| b. risk-scoring fans out and aggregates; ComputeScore receives the enriched transaction | Fallback policy sits next to thresholds and margins; ingestion stays thin; one hop from ingestion | Risk Scoring depends on three services (fan-in); becomes the most critical service                                |
| c. dedicated orchestrator service                                                       | Clean separation                                                                                  | Exceeds the 12-service limit (ADR-002) for one forwarding role                                                    |
| d. event-driven: engines consume transaction_enriched, risk-scoring joins results       | Loose coupling                                                                                    | Broker hops and join windows add latency; the caller still needs a synchronous answer                             |

## Decision

Option b. ComputeScore takes the enriched transaction and returns decision, score, reason codes and explanation. risk-scoring calls rule-engine, anomaly-detection and graph-analysis in parallel, each with its own deadline, and applies the fallback rules when a call fails or times out.

## Consequences

- risk-scoring is Tier 1 and needs the highest availability of the three core services.
- Every degraded decision is counted and alerted (`decision_degraded_total` by reason).
- The synchronous part of the Transaction Processing Saga is request-response, not a saga. Notification, case creation, audit and analytics follow asynchronously through events (Day 6).
- The engines do not call each other. The only shared dependency is feature-store.

## How this will be validated

- Day 5 protos match this call graph.
- Latency simulation (docs/03-architecture/latency-budget.md) and later fault-injection tests: each engine down, each engine slow.
