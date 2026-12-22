# ADR-029: Warm standby per cell, automatic failover for tier 1, and a failover counts against the error budget

Status: Accepted (Day 14)
Related: ADR-009, ADR-016, ADR-019, ADR-024, brief p.17 (A4.3), p.36. Source: [regions.yaml](../../configs/delivery/regions.yaml). Design: [dr-plan.md](../13-dr/dr-plan.md), [failover-runbook.md](../13-dr/failover-runbook.md)

## Context

p.17 sets tier 1 (ingestion, rule engine, risk scoring) at an RPO under 1 minute and an RTO under 5 minutes, with synchronous replication inside a region, asynchronous replication across regions, MirrorMaker 2 with offset translation and DNS failover. It names Mumbai with Singapore as the second region, which RBI data localisation forbids for Indian payments (ADR-019, inconsistency E5).

Day 3 set 99.99% availability for the decision path: 4.32 minutes of failure in 30 days. A region failover within the 5 minutes of p.17 can use more than the whole month. Day 3 left open whether a failover counts against the budget.

## Decision

1. **Each cell has a second region in the same jurisdiction**: Mumbai to Hyderabad, Singapore to Malaysia (ASSUMED allowed for the markets served), Frankfurt to Ireland.
2. **Warm standby, not active-active.** The second region runs all services at half the smallest number of pods; its stores receive the data; nothing decides there. Active-active would count a card's velocity in two places and allow it twice its limit.
3. **Every tier-1 service is in tier 1**, not only the three p.17 names: every service that answers on the decision path (gateway, anomaly detection, graph analysis, feature store, customer profile). A decision waits for its slowest dependency.
4. **Automatic failover for tier 1**, when Route 53 sees the region fail 3 checks 10 s apart and PipelineDown fires in the cell for 60 s. Steps: confirm, fence the old region, promote Aurora and Valkey, scale up, switch DNS: 155 s ESTIMATE against 300 s. Tier 2 and 3 follow by runbook.
5. **A failover counts against the error budget.** About 2.6 minutes, 60% of a month. It moves the release policy to canary only; a second large outage in the same 30 days freezes releases. Zone losses, the usual failure, cause no region failover.
6. **Neo4j is restored, not replicated across regions.** The graph is derived from Kafka and the ledger; until it is restored and replayed (ESTIMATE 45 minutes), graph-analysis answers with its fallback (Day 9).
7. **When a whole cell cannot decide**, the platform fails closed. The recommendation is that the issuer keeps the card network's stand-in processing with low limits. That is a business decision, owned by the issuer's head of fraud risk.

## Alternatives considered

- **Exclude failovers from the budget.** It would keep 99.99% on paper while customers see 3 minutes of failures. The budget is for customers, so it counts.
- **Pilot light** (stores only, no pods): restarting the 15 services and warming caches does not fit 5 minutes.
- **Active-active across regions.** Doubles velocity limits during a split, or needs a global counter that adds a cross-region round trip to every decision (the budget allows 100 ms in total).
- **Stretched Neo4j cluster.** 1,100 km of latency inside a consensus cluster slows every write; the graph can be rebuilt.
- **Manual failover only.** A person paged at night does not decide within 5 minutes.

## Consequences

- RPO for Aurora is the Global Database lag (typically under 1 s, the managed RPO setting 20 s); Kafka loses at most the MirrorMaker lag. Consumers may see events twice after a failover; they are idempotent by event id (Day 4).
- The warm pods of the second region cost about 2,500 to 2,800 USD a month per cell at list prices, a fifth of its compute and 6 to 7% of its bill; the replicated stores of the second region come on top ([cost model](../11-infrastructure/cost-model.md)).
- A wrong failover (the first region recovers) is not reversed at once: going back is a planned switchover.
- Nothing of the regions, replication or DNS is built here. Game day CH-08 twice a year proves the runbook; until then the 155 s are an estimate.
