# Graph pruning and maintenance

Source: p.34, parts 2, 3 and 5. Diagram: [sync](../../diagrams/graph/sync.md). Statements: [updates](../../configs/graph/updates/). Built and tested against Neo4j unless the table says otherwise.

| Id | Job | When (UTC) | Runs on |
|---|---|---|---|
| GM-01 | Remove edges whose last event is older than 180 days, archive first | daily 03:00 | primary |
| GM-02 | Compare the last day with the ledger and repair | daily 02:00 | primary |
| GM-03 | Erase a person (GDPR request) | on request, specified only | primary |
| GQ-04, GQ-05 | Communities and centrality | daily 01:00 | replica, result to primary |

One pod may run them. In the cluster they are CronJobs with the image of the service and the profile `upkeep` ([graph-upkeep.yaml](../../samples/kubernetes/base/graph-upkeep.yaml)), one run per cell at a time.

## GM-01 Pruning

1. Read up to 5,000 edges with the last event before the limit. An index on that property finds them.
2. Write them to the archive: one compressed file, complete or not there at all.
3. Delete exactly these edges by id. Repeat until none is left, for every edge type.
4. Delete nodes without any edge.

| Question | Decision |
|---|---|
| Age of what? | The **last** event. An edge that is used every week stays, even if it is 3 years old |
| Crash between 2 and 3 | The batch is archived twice. Nothing is lost |
| Registrations and home addresses | Not pruned by age. They are facts, not events, and end with a profile event |
| Known devices of fraudsters | The node stays without edges, so it is recognised when it comes back |
| Many small transactions | A delete of millions of edges in one transaction would need too much memory and block updates |

The archive is for investigations. Its files are JSON lines with both ends, type and properties, and can be loaded again. It holds pseudonymous personal data and is deleted 5 years after the last event ([retention](../10-security/compliance.md)).

## GM-02 Reconciliation

Kafka delivers every event at least once, and the consumer counts it once. Gaps still happen: a message in the dead letter topic, or a restored backup.

1. Read the transactions of the last day from the ledger, 500 at a time.
2. For each one, ask whether payment, device, IP address, delivery address and transfer are in the graph with at least that time.
3. Write what is missing with the normal update. A payment that was already there is not counted again.
4. Report the number of incomplete ones. Above 0.1% (TARGET) it is an incident, not a repair.

Limit: if a *later* payment has the same card and the same merchant, the older one counts as present, although its count may be missing. The link itself is right, and only links are used in decisions.

transaction-ingestion has a ledger since Day 10, but no read API for it yet. The job is built against an interface, and the repair is tested.

## GM-03 Erasure

Delete the Customer node with its registrations and replace its hash in the archive. Cards and accounts stay as pseudonyms for as long as the transaction data must be kept. The periods are set per jurisdiction in [compliance.md](../10-security/compliance.md).

## Indexes

Every node key has a uniqueness constraint. It is an index, and it also keeps two consumers from creating the same device twice. The list is in [schema.md](schema.md).

p.34 calls the full-text index `merchant_name`, but the property on p.33 is `name`. The index has the name from p.34 and covers the property from p.33.

## Growth of the database

| | Value | Basis |
|---|---|---|
| Size per card, with device, address, accounts and 3 merchants | 2.6 KB (2,600 MB for 1 million cards) | MEASURED |
| 20 million active cards | about 52 GB | ESTIMATE, number of cards ASSUMED |

The lookup is fast only while its part of the graph is in memory. Page cache should therefore be as large as the database. Old edges that nobody reads would push out those that are needed. That is the technical reason for pruning.
