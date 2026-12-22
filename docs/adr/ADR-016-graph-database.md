# ADR-016: Neo4j as graph database

Status: Accepted (Day 9). The purchase of the Enterprise Edition needs approval: the cost model of Day 14 assumes 60,000 USD a year per cell, its largest single uncertainty
Related: ADR-017, brief pp.11, 34. [Persistence](../03-architecture/persistence.md)

## Context

p.11 recommends Neo4j and asks for a justification against Amazon Neptune and JanusGraph by query complexity, scalability and operation.

## What the service needs

| Need | Size |
|---|---|
| Two steps around a payment, with counts and limits | 3,000 per second at peak, 25 ms p99 |
| Patterns over 4 to 5 edges | the same, at the same time |
| Louvain, PageRank, conductance, betweenness | nightly, on the whole graph |
| Updates | 3,000 payments per second at peak |
| One transaction for data and Kafka position | yes |

## Alternatives considered

| | Neo4j (chosen) | Amazon Neptune | JanusGraph |
|---|---|---|---|
| Query complexity | Cypher. All patterns are short files | openCypher and Gremlin. Our queries would need changes | Gremlin. Patterns become code |
| Algorithms | library in the database, all four included | a separate product, Neptune Analytics | none included; Spark jobs |
| Transactions | ACID | ACID | depends on the backend; Cassandra has no ACID across nodes |
| Scaling of reads | replicas (Enterprise) | [up to 15 replicas on shared storage](https://docs.aws.amazon.com/neptune/latest/userguide/intro.html) | many machines |
| Scaling of writes | one primary | one primary | many machines |
| Operation | ours, or the managed service | managed | ours, plus Cassandra and a search index |
| Other clouds, tests on a laptop | yes | only AWS | yes |

## Decision

Neo4j 5.26, the long-term version, [supported until 6 June 2028](https://support.neo4j.com/s/article/115013134648-Neo4j-Supported-Versions). Development and tests use the Community Edition, production the Enterprise Edition.

JanusGraph wins when one machine cannot take the writes. Our measured capacity is 1,940 payments per second with one laptop container, against 3,000 at peak. So this is the risk of the decision: the target machine has to be measured before the purchase ([sync](../08-graph/sync.md)). Neptune is the closest alternative and the better one if everything already runs on AWS and nobody can operate a database. ShieldPay may need to stay in a given country or cloud, which speaks against a product of one provider.

## The cost that the brief does not mention

| Feature | Community | Enterprise |
|---|---|---|
| [Cluster and read replicas](https://neo4j.com/docs/operations-manual/current/clustering/) | no | yes |
| [Algorithms on more than 4 cores](https://neo4j.com/docs/graph-data-science/current/installation/System-requirements/) | no | with a licence |
| Backup without stopping | no | yes |

The replica that p.34 asks for therefore needs the paid edition. There is no public list price for it, so the [cost model](../11-infrastructure/cost-model.md) assumes 60,000 USD a year per cell (ASSUMED) until a quote replaces it.

**Without the money:** one Community instance for the decisions, and every night a second one that starts from a dump for the analysis. This loses automatic failover. Until a restart the platform uses the fallback without graph, under which 64.8% instead of 67.1% of the fraud is declined (SIMULATED). It is possible, because the graph is a signal and not a system of record: everything in it can be read again from Kafka and the ledger.

## Consequences

- All access goes through the interfaces GraphReader, GraphWriter and GraphMaintenance. Cypher is only in `configs/graph`, the driver only in graph-neo4j.
- Neo4j plans queries again when the data grows, which is too slow for a decision. The service has to plan them itself ([design](../08-graph/graph-design.md#query-plans)).
- Writes have one primary. Above its limit the graph would have to be divided by market.
- The replica [copies asynchronously](https://neo4j.com/docs/operations-manual/current/clustering/introduction/) and can be behind. This does not matter for nightly jobs. Decisions read the primary.
