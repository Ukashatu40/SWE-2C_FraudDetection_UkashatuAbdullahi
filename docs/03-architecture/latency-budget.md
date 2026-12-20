# Decision-path latency budget (Day 3)

Sources: pp.6, 12, 15, 25, 31.
Labels: [PDF] stated in the brief. TARGET is an allocation I set, not a measurement. ESTIMATE is reasoned, not measured. SIMULATED comes from latency_sim.py using TARGET inputs. Nothing here is MEASURED.

## 1. Reconciling the brief's numbers

The brief gives three latency figures that read as conflicting: critical path p99 100 ms (p.6), auto-approve and auto-decline under 100 ms (p.12), and whole pipeline p50 under 50, p95 under 150, p99 under 200 ms (p.15). They are consistent once two scopes are named:

| Scope            | From to                                                                                            | Targets                                       | Source         |
| ---------------- | -------------------------------------------------------------------------------------------------- | --------------------------------------------- | -------------- |
| X, decision path | transaction-ingestion receives the request (after the gateway) to decision returned to the gateway | p99 at most 100 ms                            | [PDF pp.6, 12] |
| Y, end to end    | gateway ingress to response egress                                                                 | p50 under 50, p95 under 150, p99 under 200 ms | [PDF p.15]     |

Y = X + gateway + response overhead. I read "from transaction ingestion to risk decision" (p.6) as including ingestion's own validation and enrichment. That is the stricter reading. If the brief meant only the engine calls, X would be easier to meet.

## 2. Synchronous versus asynchronous

| Step                                                     | Timing                            | Reason                                                         |
| -------------------------------------------------------- | --------------------------------- | -------------------------------------------------------------- |
| Validate, normalise, idempotency check                   | Sync                              | Needed before anything else                                    |
| Profile lookup, local IP geolocation, device-risk lookup | Sync, parallel, 15 ms deadline    | Features for rules and ML                                      |
| Persist transaction and outbox                           | Sync, parallel with enrichment    | No decision without a record                                   |
| Feature retrieval by engines                             | Sync                              | Decision needs current features                                |
| Rules, ML score, graph lookup                            | Sync, parallel                    | The detection itself                                           |
| Aggregate, thresholds, explanation, persist decision     | Sync                              | The response                                                   |
| Graph update from the transaction                        | Async                             | [ADR-017](../adr/ADR-017-asynchronous-graph-update.md): 1-5 s staleness vs 5-15 ms added if sync [PDF p.12] |
| Deep graph analytics (community, PageRank, centrality)   | Async batch on a read replica     | Runs for minutes [PDF p.34]; decision path reads stored scores |
| Notification, case creation, audit, analytics            | Async via outbox and Kafka        | Not needed to answer the caller                                |
| Step-up authentication                                   | After the decision, SLA under 5 s | [PDF p.12]                                                     |

Open risk: velocity counters. If windowed counts are updated from Kafka (seconds of lag), a burst of transactions inside one second does not see itself, and velocity rules miss it. Direction: counters are incremented atomically in Redis at decision time (read-your-writes), inside the feature retrieval budget below. Decided Days 7 and 8.

## 3. Budget table, decision path

All values in ms. p95 follows from a lognormal fit to the TARGET p50 and p99. Engine rows are as seen by risk-scoring: they include the hop, sidecars, serialisation and the engine's own feature-store call.

| Component                                                                             | p50 | p95 | p99 | Timeout or deadline  | Fallback                                                                          | Basis    |
| ------------------------------------------------------------------------------------- | --: | --: | --: | -------------------- | --------------------------------------------------------------------------------- | -------- |
| API gateway, scope Y only (TLS, JWT RS256, rate-limit counter, schema check, routing) |   3 |   7 |  10 | Upstream timeout 180 | Rate-limit store down: per-instance local limits; authentication is never skipped | ESTIMATE |
| Ingestion intake: validate, normalise, idempotency                                    |   2 |   4 |   6 | none                 | Duplicate key returns the stored decision                                         | ESTIMATE |
| Profile lookup (customer-profile)                                                     |   3 |   6 |   8 | 15                   | Default population profile; flag enrichment_degraded                              | ESTIMATE |
| Local IP geolocation (in-process database)                                            |   1 |   2 |   2 | none                 | Omit geo features                                                                 | ESTIMATE |
| Device-risk lookup (third party)                                                      |   5 |  11 |  15 | 15                   | Omit device signal; flag enrichment_degraded                                      | ESTIMATE |
| Persist transaction and outbox (parallel with enrichment)                             |   3 |   6 |   8 | 20                   | Fail closed: retryable error, no decision without a record                        | ESTIMATE |
| Enrichment group (max of the four above)                                              |   5 |  11 |  15 | 15                   | as above                                                                          | TARGET   |
| Hop ingestion to risk-scoring                                                         |   1 |   2 |   3 | none                 | none                                                                              | ESTIMATE |
| risk-scoring pre-processing (config from local cache)                                 |   1 |   2 |   2 | none                 | none                                                                              | ESTIMATE |
| rule-engine Evaluate                                                                  |   6 |  14 |  20 | 30                   | Skip rules; conservative thresholds; mark degraded                                | TARGET   |
| anomaly-detection Score (inference under 10 ms [PDF p.15])                            |   6 |  13 |  18 | 25                   | Rules-only scoring with stricter approval threshold [PDF p.25]                    | TARGET   |
| graph-analysis AnalyseRelationships (bounded lookup; ceiling 50 [PDF p.15])           |   8 |  18 |  25 | 35                   | Proceed without graph; add configurable score margin [PDF p.25]                   | TARGET   |
| Fan-out group (max of three, capped by deadlines)                                     |   8 |  22 |  30 | 35                   | as above                                                                          | TARGET   |
| Aggregation, thresholds, explanation assembly                                         |   1 |   3 |   5 | none                 | none                                                                              | ESTIMATE |
| Persist decision and outbox                                                           |   3 |   6 |   8 | 20                   | Fail closed                                                                       | ESTIMATE |
| Response path, scope Y only                                                           |   2 |   4 |   5 | none                 | none                                                                              | ESTIMATE |

Hand sums of the per-stage figures (conservative, because they add p99s):

| Scope | p50 | p95 | p99 | Brief target                | Result      |
| ----- | --: | --: | --: | --------------------------- | ----------- |
| X     |  21 |  50 |  69 | p99 at most 100             | 31 ms spare |
| Y     |  26 |  61 |  84 | p50 <50, p95 <150, p99 <200 | within      |

Worst case inside X when every deadline is hit at once: 6 + 15 + 3 + 2 + 35 + 5 + 20 = 86 ms. Deadlines bound latency structurally, but the price is a degraded decision, so the degraded share is tracked as its own metric.

Engine p99 decomposition (ESTIMATE):

| Engine            | Hop and sidecars | feature-store call |                                 Own compute | Headroom | p99 |
| ----------------- | ---------------: | -----------------: | ------------------------------------------: | -------: | --: |
| rule-engine       |                3 |                  5 | 5 (compiled rules in memory, short-circuit) |        7 |  20 |
| anomaly-detection |                3 |                  5 |               8 (inference, under 10 [PDF]) |        2 |  18 |
| graph-analysis    |                3 |                  0 |  15 (indexed two-hop lookup, stored scores) |        7 |  25 |

## 4. Simulation

`samples/latency-sim/latency_sim.py` models each stage as lognormal fitted to its TARGET p50 and p99, takes the max over parallel stages, and applies deadlines. The parameter f is the share of log-variance shared by all stages in a request (correlated tails). Marginal p50 and p99 per stage are preserved. 2,000,000 requests, seed 42.

| Tail multiplier on every p99 | f   | X p50 / p95 / p99  | Y p50 / p95 / p99   | Degraded decisions |
| ---------------------------- | --- | ------------------ | ------------------- | ------------------ |
| 1x (TARGET)                  | 0.0 | 25.3 / 36.3 / 42.9 | 30.9 / 42.5 / 49.2  | 0.35%              |
| 1x                           | 0.5 | 23.2 / 42.5 / 54.2 | 28.5 / 51.6 / 65.5  | 0.33%              |
| 1x                           | 0.8 | 21.8 / 44.8 / 59.9 | 26.9 / 55.0 / 73.5  | 0.27%              |
| 2x                           | 0.0 | 31.9 / 51.7 / 60.0 | 38.6 / 59.9 / 69.9  | 8.40%              |
| 2x                           | 0.5 | 26.9 / 64.3 / 82.9 | 32.7 / 78.2 / 104.1 | 7.19%              |
| 2x                           | 0.8 | 23.3 / 69.6 / 94.0 | 28.7 / 85.8 / 120.4 | 5.61%              |

Reading it:

- At 1x the budget holds with room: X p99 is 43 to 60 ms against 100. The hand sum (69) is higher because adding p99s overstates a serial chain.
- Correlation matters. Moving f from 0 to 0.8 raises X p99 by about 17 ms.
- At 2x worse tails, X p99 reaches 94 ms at f = 0.8, still under 100, but 6 to 8% of decisions hit a deadline and fall back to weaker detection. The real cost of slow engines is accuracy, not the 100 ms limit. Alert on the degraded share (Day 12).
- Y at 2x and f = 0.5 or 0.8 (104 and 120 ms) stays under the 200 ms ceiling.

## 5. Why this is not a proof

1. The inputs are TARGETs. The simulation is only as good as them.
2. p99 of a sum is not the sum of p99s. With three parallel calls each at its own p99, the chance that all three finish inside it is about 0.99^3 = 97%, so the group p99 is above each member. That is why the group target (30) exceeds the slowest member (25).
3. Tails are correlated in practice (GC pauses, noisy neighbours, a shared Redis). The f rows show the sensitivity.
4. Queueing is not modelled. The budget assumes CPU utilisation of about 60% or less per pod (ASSUMED).
5. A time-out is never retried, because the budget is gone; it leads to the fallback. A refused connection (UNAVAILABLE) is retried once inside the same deadline, so it adds no time to the worst case ([service policies](../../configs/grpc/service-policies.yaml)). The simulation does not include it.
6. Replace the TARGET inputs with measured ones when any implementation exists (ENH-05), and relabel those numbers MEASURED.

## 6. Open items

- Closed on Day 7: feature-store owns the counters and records during the read ([ADR-010](../adr/ADR-010-velocity-counters-at-decision-time.md)). First measurements are in the [rule engine design](../06-rules/rule-engine-design.md).
- Fail-closed persistence is a policy choice. Whether the issuer uses network stand-in processing during an outage is a business decision reviewed on Day 14.
- Closed on Day 9: the graph is updated asynchronously. With a synchronous write (p50 5 ms, p99 15 ms) the same simulation gives X p99 of 48 to 70 ms, and 0.75 to 1.70% of the decisions would miss a deadline ([sync](../08-graph/sync.md)).
