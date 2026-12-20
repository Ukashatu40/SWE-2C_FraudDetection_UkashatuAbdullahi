# Graph synchronisation

Source: pp.12, 34. Decision: [ADR-017](../adr/ADR-017-asynchronous-graph-update.md). Diagram: [sync](../../diagrams/graph/sync.md). Code: module graph-analysis, package `adapter.in.kafka`.

| Part (p.34) | Where | Built |
|---|---|---|
| 1 Kafka consumer | below | yes |
| 2 Daily reconciliation | [maintenance.md](maintenance.md) GM-02 | repair yes, ledger API no |
| 3 Pruning and archive | [maintenance.md](maintenance.md) GM-01 | yes, archive as files |
| 4 Read replica | below | no, needs the Enterprise Edition |
| 5 Indexes | [schema.md](schema.md) | yes |

## Synchronous or asynchronous?

| | Synchronous: write, then read | Asynchronous: Kafka |
|---|---|---|
| Added time per decision, brief | 5 to 15 ms | 0 |
| One payment written, 1 million cards | p50 12 ms, p99 48 ms (MEASURED). Slower than the brief assumes, and above the deadline of 35 ms for the whole graph call | not on the path |
| p99 of the decision path (SIMULATED, see below) | 48 to 70 ms | 43 to 60 ms |
| Decisions that miss a deadline (SIMULATED) | 0.75 to 1.70% | 0.27 to 0.35% |
| Payments per second (MEASURED) | 81 with one writer, 283 with eight | 1,268 with one writer, 1,940 with four |
| Primary fails over | every write fails, and the decisions with it | Kafka waits, decisions continue |
| Age of the graph | 0 | 1 to 5 s [PDF], alert above 5 s |

The simulation is the [latency budget](../03-architecture/latency-budget.md) with one more step before the graph lookup, p50 5 ms and p99 15 ms as in the brief: `latency_sim.py 1.0 5 15`.

Latency alone does not decide it: 5 to 10 ms more would still fit into 100 ms. These three points do:

1. **The service would become part of every decision.** Today a failure of the graph costs a signal. A synchronous write that must succeed would cost the decision.
2. **More decisions without a graph.** The write eats the reserve of the deadline, so the graph is *missing* more often in order to be *newer*.
3. **The staleness costs almost nothing.** See the next section.

## What is lost in 5 seconds

The lookup starts at the device, IP address and delivery address **of the payment itself**. The edge of this payment does not have to exist. Only the links of *other* cards can be too new.

| Previous fraud at the same device, IP or address | Fraudulent transactions (SIMULATED) |
|---|---:|
| none | 44.8% |
| up to 5 s before | **0.0%** |
| 5 to 60 s before | 0.2% |
| more than 60 s before | 55.1% |

A label arrives hours after the fraud. Compared with that, 5 seconds are nothing. The data has no attack that uses many cards on one device within seconds. For such a burst there are the windows of the [feature store](../07-ml/feature-store.md), which count during the decision (cards per device, transactions per IP address).

## The consumer

| Group | Topic | What it writes |
|---|---|---|
| graph-analysis.graph-updater | fraud.transactions.enriched | card, merchant, device, IP address, delivery address, account, transfer |
| graph-analysis.identity-updater | fraud.profiles.updates | phones, emails, home addresses. The event has the complete list, so what is missing in it has ended |
| graph-analysis.label-updater | fraud.cases.events | fraud labels |

Update logic [PDF p.34]: create a node if it does not exist (MERGE on the key), create the edge or update it with the latest data.

| Problem | Solution |
|---|---|
| An event arrives twice | The Kafka position is stored **in Neo4j, in the same transaction** as the data. Events before it are skipped. So counts are right, without a list of processed events |
| A consumer restarts | It asks the graph where to continue, not Kafka |
| An old event arrives late | It never overwrites newer values |
| Two consumers update one merchant | Rows are sorted by merchant, and the driver repeats a transaction after a deadlock |
| The database is down | The same batch is tried again after a random pause. Nothing is skipped |
| One message is broken | It goes to fraud.dlq.graph-analysis, with the headers of the [DLQ strategy](../04-events/dlq-strategy.md). If the database refuses a batch, the batch is halved until the bad message is alone |
| A failed profile lookup | No customer node. Otherwise all these payments would share one "unknown" customer |

Batches have up to 500 events. A quiet topic is read every 200 ms, so the graph should be a few seconds behind at most. In the smoke test a payment and its label were visible after 1.3 to 3.7 seconds (MEASURED, 4 runs). The metric is `graph_update_lag_seconds`.

Tested with a real broker and a real database ([GraphConsumerTest](../../samples/platform/graph-analysis/src/test/java/com/shieldpay/fraud/graphanalysis/adapter/in/kafka/GraphConsumerTest.java)): database failure, lost answer, unreadable message, refused message, and restart with a new group. Every good transaction is counted once.

### Not fast enough for the peak on this machine

The platform expects 3,000 payments per second at peak. The laptop stores 1,940 with four writers. At that rate the graph would fall behind by 1,060 payments per second, so 10 minutes of peak would leave it more than 5 minutes behind.

- Decisions do not slow down. They use a graph that is a few minutes old, and the alert on the lag (Day 12) should fire.
- A server with fast local disks should be quicker (ASSUMED, not measured). `graph-latency.sh` has to be run on the real machine before it is bought.
- More writers help less than expected, because they wait for each other at popular shops and public places. If the real machine is too slow as well, the first step is to write the links to shops less often: no decision reads them, except the triangulation template.

## Read replica

| Work | Database | Why |
|---|---|---|
| Lookups of decisions | primary | newest data, milliseconds |
| Updates | primary | only it can write |
| Louvain, PageRank | replica | needs much memory and all cores for seconds to minutes |
| Write the result | primary | a few thousand properties, in one transaction |

MEASURED with 1 million cards on one laptop: 258 seconds for projection, Louvain, conductance and PageRank. With 20 million cards that would be about 1.5 hours and 20 GB for the copy in memory, if both grow with the number of cards (ESTIMATE). This is why it belongs on a machine of its own.

The service has two addresses for this, `NEO4J_URI` and `NEO4J_ANALYTICS_URI`. The algorithm works on a copy in memory, which is removed afterwards even after an error. If the analysis fails, the result of the night before stays, and `graph_communities_refreshed_seconds` shows its age.
