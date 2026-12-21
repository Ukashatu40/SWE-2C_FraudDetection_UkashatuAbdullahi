# Graph analysis design

Source: pp.11, 12, 33, 34. Decisions: [ADR-016](../adr/ADR-016-graph-database.md), [ADR-017](../adr/ADR-017-asynchronous-graph-update.md). Component diagram: [graph-analysis](../../diagrams/c4/c4-l3-graph-analysis.md). Settings: [policy.yaml](../../configs/graph/policy.yaml). Code: [samples/platform](../../samples/platform/README.md), modules graph-core, graph-neo4j, graph-analysis.

| Deliverable (p.34) | Where |
|---|---|
| Schema: nodes, edges, properties, indexes | [schema.md](schema.md), [diagram](../../diagrams/graph/schema.md) |
| Cypher patterns with input and output | [queries.md](queries.md), [templates.md](templates.md) |
| Synchronisation | [sync.md](sync.md) |
| Pruning and maintenance | [maintenance.md](maintenance.md) |
| Evidence | [graph-study.md](graph-study.md) (SIMULATED), [graph-latency.md](graph-latency.md) (MEASURED) |

## The model

People (Card, Customer, Account) never point at each other directly. They meet at something they share: a device, an IP address, a phone, an email, an address. The one exception is a transfer between two accounts.

The brief names edges such as SHARED_DEVICE, which could also mean an edge from card to card. That model fails for popular nodes: 1,000 cards behind one IP address would need 499,500 edges instead of 1,000.

| Name on p.11 | In our graph |
|---|---|
| transacted_with, shared_device, shared_address, same_beneficiary | edges of the same name |
| shared_phone | not in the edge list of p.33. Two customers with REGISTERED_PHONE to the same phone |
| linked_via_transaction | derived: two cards at the same merchant. Not used, because almost everybody shares a supermarket |

Three things were missing in our own events and had to be added: the delivery address of a transaction, the phone, email and home address of a customer, and what belongs to the fraudster in a closed case.

## One request

1. Read the neighbourhood (GQ-01) and the four templates (GT-01 to GT-04) at the same time. Each is one round trip.
2. The lookup starts at what the payment uses: device, IP address, delivery address, payee. Then it reads what the customer registered, and the past of the card.
3. It counts the other people at each place: fraudsters, victims, and those who came within 7 days.
4. The score is calculated in Java. If only the templates fail, the answer is marked degraded.

### Query plans

Neo4j plans a query before it runs it, and plans again when the graph has grown. That took about 0.5 seconds, while a lookup may take 30 ms (MEASURED on a laptop). The first smoke test showed the effect: after a start, and after growth, many lookups in a row ran into the limit and the decisions were made without the graph.

| Problem | Solution |
|---|---|
| A stored plan becomes old | Lookups always use the stored plan (`replan=skip`). The service renews the plans before it is ready, and every hour |
| Every combination of empty fields, and even other text lengths, needs its own plan | All values are passed as one map, which has no types inside. One plan fits every payment |

Lookups over the limit in one run of the smoke test: 70 before, 1 after.

### How far to look

p.11 says that 2 steps are riskier than 6. How much a step says depends on the data, so we measured it: in the first version a third step reached known fraud from a third of all genuine cards (SIMULATED). The decision path therefore stops after two steps. Analysts can search up to six (GQ-02).

### Public places

A mobile network, a parcel locker or an office connects thousands of strangers. A node with more people than its limit is public: it is not followed, and a fraud label on it is ignored. Limits are 50 for devices, IP addresses and accounts, 20 for addresses, 10 for phones, 5 for emails (starting values). Counting stops at 51, so the largest node costs no more than a small one.

### Victims are not suspects

| Case | Treatment |
|---|---|
| The card of a victim | label `compromised`, never a reason against its owner |
| Device and address of the thief | label `confirmed` |
| The thief used this card before, unnoticed | the card is linked to the thief's device. It is reported as `card_used_by_fraudster_before` and **not scored** |

The last row came from the study. In the first version every false alarm with one step had this cause: 1,088 genuine payments (SIMULATED) by people who had been robbed. The right reaction is a new card, not a declined payment.

## Score

Each finding has a strength between 0 and 1. Findings are combined as independent evidence: 1 - (1 - a)(1 - b)... times 1000.

| Finding | Strength |
|---|---:|
| The card or its owner belongs to a fraudster (0 steps) | 0.95 |
| The payment uses a device, address or account of a fraudster (1 step) | 0.80 |
| It shares one with a fraudster (2 steps) | 0.60 |
| Template GT-02, GT-03 or GT-04 / GT-01 | 0.80, 0.70, 0.70 / 0.60 |
| Community | 0.70 x its suspicion |
| More than 10 new connections in 7 days | 0.30 |

These strengths are starting values. What a graph score means as a probability is measured in the study and stored in the [scoring policy](../../configs/risk-scoring/policy.yaml).

## Communities and the modularity threshold

p.11 asks for a modularity threshold for flagging a community. Modularity describes the division of the **whole** graph, from about 0 (no groups) to 1. It has no value for one community. In our data it is 0.997 every night, because most people are connected to nobody. A limit on it would flag everything or nothing. So there are two levels:

| Level | Rule |
|---|---|
| The whole result | used only if modularity is at least **0.3**; otherwise the result of the night before stays |
| One community | at least 3 customers, and **conductance** at most 0.1: at most 10% of its connections lead out. That is the "weakly connected to the rest" of p.11 |
| Suspicion | the share of confirmed fraudsters among its customers, or 0.8 if at least 80% of its accounts are younger than 150 days. Flagged from 0.5 |

0.3 is a common lower bound for a clear group structure (ASSUMED as starting value). The second way needs no label, so it finds a ring before its first fraud. In the study it flagged the five planted rings and nothing else, every night.

### What the size of the graph taught

The first version of GQ-04 looked up the conductance of each community in a list. With 200 communities in the study this took no time. With 333,000 it did not finish. Now both lists are joined by grouping, so the work grows with the number of communities and not with its square. The members are only fetched for communities with new accounts or known fraudsters.

## Centrality

PageRank runs every night. The top 100 get a rank, which analysts see in the decision. It is **not scored**: in the data the most central nodes are offices and parcel lockers. Being central is not suspicious. Being central *and new* is, and the growth rule and GT-04 cover that.

Betweenness finds accounts through which money passes (GQ-06). It is a query for analysts.

## What it costs and what it brings

| | Result | Basis |
|---|---|---|
| AnalyseRelationships in the latency budget | p99 25 ms, deadline 35 ms | TARGET |
| Lookup and templates, 1 million cards | p50 4.0 ms, p99 14.3 ms | MEASURED, laptop |
| The same over gRPC, small graph | p50 4.4 to 4.9 ms, p99 14.1 to 22.9 ms over 4 runs | MEASURED, laptop |
| Fraud not approved at the same limits, without and with the graph | 83.1% and 88.4% | SIMULATED |
| Low and slow fraud declined, without and with the graph | 22 and 37 of 85 cases | SIMULATED |

Most of the gain is low and slow fraud, since rules and model already stop most of the rest of the invented fraud. From one step to a confirmed fraudster on, the customer is asked at least for a step-up, whatever the model says ([ADR-015](../adr/ADR-015-score-aggregation-and-fallback-limits.md), point 7). The graph does not help against everything. A stolen or cloned card that is used at the terminal has no device and no address. Rules and model have to find those.

## Metrics

| Metric | Meaning |
|---|---|
| graph_update_lag_seconds | time between a transaction and its arrival in the graph |
| graph_events_applied_total, graph_events_rejected_total | events per topic, and those in the dead letter topic |
| graph_score, graph_template_matches_total, graph_analysis_degraded_total | what the decision path sees |
| graph_compromised_cards_seen_total | cards that a fraudster has used and that still pay |
| graph_modularity, graph_communities, graph_communities_suspicious, graph_communities_refreshed_seconds | nightly analysis |
| graph_edges_pruned_total, graph_reconciled_total, graph_reconciled_incomplete_total | maintenance |

Alerts: `GraphFallback` (P2) and `GraphStale` (P3) in [alerts](../12-observability/alerts.md).

## Privacy

The graph stores hashes only. A phone number has few possible values, so a plain hash could be guessed. The keyed hash (HMAC) of the card number is used for these as well. Erasure: the contact data disappears with the next profile event, or with GM-03 in [maintenance.md](maintenance.md).

## Not built

- The replica. The service has two addresses, for decisions and for analysis, but tests and scripts use one database.
- Signals are not published to fraud.graph.signals. They are part of the decision.
- Merchant.risk_category stays empty, because reference-data is not built.
- Nobody reacts to `card_used_by_fraudster_before` yet. It should open a task to replace the card.
