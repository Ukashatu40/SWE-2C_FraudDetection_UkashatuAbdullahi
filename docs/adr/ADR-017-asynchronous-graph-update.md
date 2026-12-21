# ADR-017: The graph is updated asynchronously

Status: Accepted (Day 9). Confirms the assumption of Day 3 in the latency budget
Related: ADR-004, ADR-005, ADR-016, brief pp.12, 34. Figures: [sync.md](../08-graph/sync.md)

## Context

p.12 offers two ways: update the graph during the decision (5 to 15 ms more, always current), or through Kafka (1 to 5 seconds behind). The choice needs numbers.

## Decision

1. The graph is updated **asynchronously** from fraud.transactions.enriched, in batches.
2. The lookup starts at the device, IP address, delivery address and payee of the payment itself, not at stored edges.
3. The Kafka position is stored in Neo4j, in the same transaction as the data.
4. A daily job compares the graph with the ledger and repairs it.

## Why

| | Synchronous | Asynchronous |
|---|---|---|
| Decision path p99 (SIMULATED) | +5 to +9 ms | 0 |
| Decisions without a graph signal (SIMULATED) | 0.75 to 1.68% | 0.27 to 0.35% |
| Fraud whose link is younger than 5 s (SIMULATED) | 0 | 0.0% |
| One write, 1 million cards (MEASURED) | p50 12 ms, p99 48 ms, on the path | not on the path |
| Failure of the primary | stops decisions, or loses updates | decisions continue, updates wait |

With the 5 to 15 ms of the brief, synchronous would also fit into 100 ms. Our own measurement is slower, and its p99 is above the 35 ms that the graph call may take. It also makes decisions depend on a database with a single writer, and its benefit in our data is zero.

## Alternatives considered

- **Synchronous write before the lookup.** Rejected for the reasons above.
- **Synchronous write after the answer, without waiting.** No added time, but a crash loses the update. Kafka does the same without the loss.
- **Kafka Connect with the Neo4j connector.** Less code. But the position is not stored with the data, so a repeated batch would be counted twice, and the rules for labels would live in the configuration of a connector.

## Consequences

- A burst with many cards on one device within seconds is not seen by the graph. The windows in feature-store count during the decision and cover it (ADR-010).
- `graph_update_lag_seconds` becomes an important metric. Above 5 seconds there is an alert (`GraphStale`, P3).
- The result for 5 seconds comes from invented data. With real data the share must be measured again. If it is not small, the first step is smaller batches, not a synchronous write.
