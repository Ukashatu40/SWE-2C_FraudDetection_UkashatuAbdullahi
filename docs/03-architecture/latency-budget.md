# Decision-path latency budget (Day 3)

Sources: pp.6, 12, 15, 25, 31.
Labels: [PDF] stated in the brief. TARGET is an allocation I set, not a measurement. ESTIMATE is reasoned, not measured. SIMULATED comes from latency_sim.py using TARGET inputs. Nothing here is MEASURED except the first figure in section 6.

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
| Store the arrival and its event                          | Sync, before enrichment           | No decision without a record; the profile lookup needs the name of the card, which is in this database (since Day 10) |
| Feature retrieval by engines                             | Sync                              | Decision needs current features                                |
| Rules, ML score, graph lookup                            | Sync, parallel                    | The detection itself                                           |
| Aggregate, thresholds, explanation, persist decision     | Sync                              | The response                                                   |
| Store the decision in ingestion                          | Sync                              | A repeated request must get the same answer                    |
| Graph update from the transaction                        | Async                             | [ADR-017](../adr/ADR-017-asynchronous-graph-update.md): 1-5 s staleness vs 5-15 ms added if sync [PDF p.12] |
| Deep graph analytics (community, PageRank, centrality)   | Async batch on a read replica     | Runs for minutes [PDF p.34]; decision path reads stored scores |
| Notification, case creation, audit, analytics            | Async via outbox and Kafka        | Not needed to answer the caller                                |
| Step-up authentication                                   | After the decision, SLA under 5 s | [PDF p.12]                                                     |

Open risk: velocity counters. If windowed counts are updated from Kafka (seconds of lag), a burst of transactions inside one second does not see itself, and velocity rules miss it. Direction: counters are incremented atomically in Redis at decision time (read-your-writes), inside the feature retrieval budget below. Decided Days 7 and 8.

## 3. Budget table, decision path

All values in ms. p95 follows from a lognormal fit to the TARGET p50 and p99. Engine rows are as seen by risk-scoring: they include the hop, sidecars, serialisation and the engine's own feature-store call.

| Component                                                                             | p50 | p95 | p99 | Timeout or deadline  | Fallback                                                                          | Basis    |
| ------------------------------------------------------------------------------------- | --: | --: | --: | -------------------- | --------------------------------------------------------------------------------- | -------- |
| API gateway, scope Y only (TLS, JWT RS256, rate-limit counter, schema check, routing) |   3 |   7 |  10 | Upstream timeout 180 | Rate-limit store down: per-instance local limits; authentication is never skipped | TARGET. First figures: [gateway test](../05-apis/gateway-test-report.md) |
| Ingestion: check, hash                                                                |   1 |   2 |   2 | none                 | none                                                                              | ESTIMATE |
| Ingestion: store the arrival, repeated reference, name of the card                    |   3 |   6 |   8 | 100 (statement)      | Repeated reference returns the stored decision. Database down: retryable error, no decision without a record | ESTIMATE |
| Profile lookup (customer-profile)                                                     |   3 |   6 |   8 | 15                   | Default population profile; flag enrichment_degraded                              | ESTIMATE |
| Local IP geolocation (in-process database)                                            |   1 |   2 |   2 | none                 | Omit geo features                                                                 | ESTIMATE |
| Device-risk lookup (third party)                                                      |   5 |  11 |  15 | 15                   | Omit device signal; flag enrichment_degraded                                      | ESTIMATE |
| Enrichment group (max of the three above)                                              |   5 |  11 |  15 | 15                   | as above                                                                          | TARGET   |
| Hop ingestion to risk-scoring                                                         |   1 |   2 |   3 | none                 | none                                                                              | ESTIMATE |
| risk-scoring pre-processing (config from local cache)                                 |   1 |   2 |   2 | none                 | none                                                                              | ESTIMATE |
| rule-engine Evaluate                                                                  |   6 |  14 |  20 | 30                   | Skip rules; conservative thresholds; mark degraded                                | TARGET   |
| anomaly-detection Score (inference under 10 ms [PDF p.15])                            |   6 |  13 |  18 | 25                   | Rules-only scoring with stricter approval threshold [PDF p.25]                    | TARGET   |
| graph-analysis AnalyseRelationships (bounded lookup; ceiling 50 [PDF p.15])           |   8 |  18 |  25 | 35                   | Proceed without graph; add configurable score margin [PDF p.25]                   | TARGET   |
| Fan-out group (max of three, capped by deadlines)                                     |   8 |  22 |  30 | 35                   | as above                                                                          | TARGET   |
| Aggregation, thresholds, explanation assembly                                         |   1 |   3 |   5 | none                 | none                                                                              | ESTIMATE |
| Persist decision and outbox                                                           |   3 |   6 |   8 | 20                   | Fail closed                                                                       | ESTIMATE |
| Ingestion: store the decision and the enriched event                                  |   3 |   6 |   8 | 100 (statement)      | Retryable error; the repetition gets the same decision                            | ESTIMATE |
| Response path, scope Y only                                                           |   2 |   4 |   5 | none                 | none                                                                              | ESTIMATE |

Hand sums of the per-stage figures (conservative, because they add p99s):

| Scope | p50 | p95 | p99 | Brief target                | Result      |
| ----- | --: | --: | --: | --------------------------- | ----------- |
| X     |  26 |  60 |  81 | p99 at most 100             | 19 ms spare |
| Y     |  31 |  71 |  96 | p50 <50, p95 <150, p99 <200 | within      |

Worst case inside X when every deadline is hit at once, and the two writes of ingestion take their p99: 10 + 15 + 3 + 2 + 35 + 5 + 20 + 8 = 98 ms. With the full deadline of ComputeScore (66) it is 99 ms. On Day 10 that deadline went down from 70 to 66 ms to make room for the second write of ingestion. There is no reserve left in this case. Deadlines bound latency structurally, but the price is a degraded decision, so the degraded share is tracked as its own metric.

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
| 1x (TARGET)                  | 0.0 | 30.5 / 41.9 / 48.6 | 36.1 / 48.1 / 54.9  | 0.35%              |
| 1x                           | 0.5 | 28.3 / 50.4 / 63.7 | 33.6 / 59.5 / 75.1  | 0.34%              |
| 1x                           | 0.8 | 26.9 / 53.6 / 70.9 | 32.0 / 63.9 / 84.5  | 0.27%              |
| 2x                           | 0.0 | 37.5 / 58.2 / 67.3 | 44.2 / 66.4 / 77.0  | 8.40%              |
| 2x                           | 0.5 | 32.2 / 75.6 / 98.5 | 38.0 / 89.7 / 119.6 | 7.19%              |
| 2x                           | 0.8 | 28.5 / 83.4 / 114.0 | 33.9 / 99.8 / 140.3 | 5.66%              |

Reading it:

- At 1x the budget holds with room: X p99 is 49 to 71 ms against 100. The hand sum (81) is higher because adding p99s overstates a serial chain.
- Correlation matters. Moving f from 0 to 0.8 raises X p99 by about 22 ms.
- **At 2x worse tails the target can be missed:** X p99 reaches 98 ms at f = 0.5 and 114 ms at f = 0.8. Before Day 10 it was 94 ms. The difference is the second write of ingestion. And 6 to 8% of decisions hit a deadline and fall back to weaker detection. Slow engines cost accuracy first and the limit second. The alert `FullSignalRatioLow` watches the degraded share.
- Y at 2x and f = 0.5 or 0.8 (120 and 140 ms) stays under the 200 ms ceiling.

## 5. Why this is not a proof

1. The inputs are TARGETs. The simulation is only as good as them.
2. p99 of a sum is not the sum of p99s. With three parallel calls each at its own p99, the chance that all three finish inside it is about 0.99^3 = 97%, so the group p99 is above each member. That is why the group target (30) exceeds the slowest member (25).
3. Tails are correlated in practice (GC pauses, noisy neighbours, a shared Redis). The f rows show the sensitivity.
4. Queueing is not modelled. The budget assumes CPU utilisation of about 60% or less per pod (ASSUMED).
5. A time-out is never retried, because the budget is gone; it leads to the fallback. A refused connection (UNAVAILABLE) is retried once inside the same deadline, so it adds no time to the worst case ([service policies](../../configs/grpc/service-policies.yaml)). The simulation does not include it.
6. Replace the TARGET inputs with measured ones when any implementation exists (ENH-05), and relabel those numbers MEASURED.

## 6. First measurement

Since Day 10 the whole scope X runs in the [smoke test](../../samples/platform/smoke_test.py): in four runs of 5,000 payments p50 15 to 17 ms, p99 35 to 75 ms, p99.9 82 to 191 ms, and 1 to 9 payments without an answer (MEASURED, one caller, one laptop, real PostgreSQL, Kafka, Redis and Neo4j, no sidecars, no customer-profile and no device-risk lookup). The p99 changes by a factor of two between runs, because everything shares one laptop. It shows that the structure works. It is not a load test.

## 7. Open items

- Closed on Day 7: feature-store owns the counters and records during the read ([ADR-010](../adr/ADR-010-velocity-counters-at-decision-time.md)). First measurements are in the [rule engine design](../06-rules/rule-engine-design.md).
- Fail-closed persistence is a policy choice. Whether the issuer uses network stand-in processing during an outage is a business decision; Day 14 recommends keeping stand-in with low limits for the case that a whole cell cannot decide ([ADR-029](../adr/ADR-029-failover-and-error-budget.md)).
- Closed on Day 9: the graph is updated asynchronously. With a synchronous write (p50 5 ms, p99 15 ms) the same simulation gives X p99 of 54 to 80 ms, and 0.75 to 1.68% of the decisions would miss a deadline ([sync](../08-graph/sync.md)).
