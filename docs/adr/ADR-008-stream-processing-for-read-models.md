# ADR-008: Kafka Streams for the CQRS read models

Status: Accepted (Day 6)
Related: ADR-001 (Java), ADR-005 (event format and delivery), configs/events/read-models.yaml

## Context

The brief asks for five CQRS read models fed by Kafka, with a Kafka Streams or ksqlDB topology [PDF p.31]. Two of them need data that no topic can hold: model performance and rule precision need fraud labels, which arrive 30 to 90 days after the transaction, while topics keep 7 days.

## Decision

1. Kafka Streams, embedded in the analytics service, exactly-once inside Kafka. Sinks are idempotent upserts of complete aggregates, because writes to a database are at-least-once.
2. Counters and rates that need no label are streaming: fraud statistics, geo heat map, rule hit counters, case backlog.
3. Anything that needs a label is a daily batch over raw ingest tables (scores, labels, alerts, rule hits), kept 120 to 400 days. Streams ingest those tables; the batch joins them. Metrics carry a label cohort age (7, 30, 60, 90 days), and promotion decisions use cohorts of 30 days and older.
4. The case timeline is not a stream topology: it is a projection inside case-management, written in the same transaction as the case.
5. Every read model declares a maximum staleness. The checker derives a lower bound from commit interval, sink flush, window size and grace, join delay, punctuation period and batch schedule, and rejects a declaration below it.

## Alternatives considered

- ksqlDB: SQL is quicker to write, but it needs its own server cluster, is harder to unit test than TopologyTestDriver, and its licence is the Confluent Community License rather than Apache 2.0 (verify before relying on this). Rejected.
- Flink: more capable for long state and late data, but a separate cluster and a second runtime for a 24 million transaction per day workload. Revisit if state outgrows RocksDB.
- Keep label state in streams: needs 90 days of state per transaction. Rejected in favour of a table with a daily join.

## Consequences

- The brief's real-time rule precision and model AUC cannot be delivered. They are daily, cohort-tagged, and provisional for recent days.
- Raw ingest needs about 79 GB compressed on ASSUMED sizes (to be revisited with real volumes).
- The geo heat map re-keys two streams by transaction_id, so at the 3,000 TPS design peak two repartition topics carry about 6,000 records per second.
- Open: label rows must carry transaction_id (a case may cover several transactions), and fraud.cases.events must be keyed by case_id.
