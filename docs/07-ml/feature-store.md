# Feature store

Source: pp.10, 33, 40. Features: [feature-list.md](feature-list.md) (40, all six categories). Diagram: [data flow](../../diagrams/ml/feature-store.md). Windows: [windows.yaml](../../configs/features/windows.yaml).

## Two tiers

| | Batch | Real-time |
|---|---|---|
| Content | habits of a card over 90 and 365 days | windows from 1 minute to 24 hours |
| Calculated by | Spark job, daily at 22:00 UTC | Redis script during the decision |
| System of record | PostgreSQL | the Kafka topic fraud.transactions.enriched |
| Written to Redis | midnight | at once |
| Age when read | 2 to 27 h | includes the current transaction |
| Built in the sample | reading only | yes |

**Difference from the brief.** p.33 lets a Kafka Streams application write the real-time features. Such a counter is late by up to 2 seconds, and an attack sends many transactions in that time. Here the windows are recorded during the decision ([ADR-010](../adr/ADR-010-velocity-counters-at-decision-time.md)). The consumer of the topic stays as repair path: it adds transactions whose call failed, and can rebuild Redis after a loss by replaying 24 hours.

## Keys

| Key | Type | Content | Time to live |
|---|---|---|---|
| `fs:w:{scope:entity}:stream` | sorted set, score = receive time | one entry per transaction: id, amount, and the columns that windows need | length of the stream, 10 minutes to 24 hours, renewed on every write |
| `fs:b:{cardholder:hash}` | hash | one field per batch feature | 25 hours |

- The part in braces is the cluster slot. All streams of one entity are in one slot, so one script can read them in one atomic step.
- Entities are hashes. Redis holds no card number.
- Every stream has a maximum length (100 to 1,000 entries). A busy merchant cannot fill the memory.

## Memory

| Item | Value | Basis |
|---|---:|---|
| One window entry | about 165 bytes | MEASURED, Redis 8, 10 and 60 entries |
| Entries per transaction in 24 h streams | 2 | from windows.yaml |
| 24 M transactions per day | 7.9 GB | ESTIMATE |
| Entries in streams up to 60 min, at the peak of 3,000 per second | about 4.5 GB | ESTIMATE, 2.5 entries each, 60 min |
| Batch features of 10 M cards (ASSUMED) | 1.5 GB | ESTIMATE, 82 bytes MEASURED plus key |
| **Total, without replicas** | **about 14 GB** | ESTIMATE |

Three primaries with 8 GB each and one replica per primary leave about 40% free.

## Eviction

**`noeviction`.** The usual choice for a cache, `allkeys-lru`, would silently delete windows when the memory is full. A count of 2 instead of 9 looks like a normal customer, and nobody would notice. With `noeviction` a write fails, the feature is reported as missing, the decision becomes stricter and an alert fires. Memory is limited by time to live and maximum length. The alert is at 70%.

## Daily load

1. Spark reads the history and writes the result to PostgreSQL with the date as version.
2. A check compares row count and mean values with the day before. A difference above 20% stops the load, and yesterday's values stay.
3. At midnight the new values are written to Redis in portions, with 25 hours to live.
4. Event `batch_features_loaded`.

If the job fails, the values expire after one hour of reserve, and the features count as missing. An old habit of a card would still be useful, but a value without a limit on its age cannot be trusted in a dispute. On-call has from midnight to 01:00 to repeat the load.

## Same values in training and production

| Risk | Answer |
|---|---|
| Two implementations differ | the training data is exported with the Java classes of production |
| Training sees the future | the export rebuilds the windows in the order of receipt |
| Windows differ in Redis | a test compares the script with the Java definition on 10,000 random steps |
| Batch values of today are used for an old transaction | PostgreSQL keeps them by date, and the export joins on the date of the transaction |
