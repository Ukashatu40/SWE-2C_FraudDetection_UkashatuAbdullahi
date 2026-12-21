# Dead-letter queue strategy (Day 4)

Sources: p.30 (DLQ for messages that fail deserialisation or processing after N retries), p.15 (alert levels). Values marked TARGET are my choices, not measurements.

## 1. Principle

A DLQ is for poison messages and exhausted retries. It is not for dependency outages: if Postgres or Redis is down, every message fails, and sending all of them to a DLQ would bury real poison messages and need a mass replay. During an outage the consumer pauses and lag grows instead.

## 2. Failure classes

| Class               | Examples                                                          | Action                                                                                                                                                                                                                          |
| ------------------- | ----------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| DESERIALIZATION     | Unknown schema id, corrupt bytes                                  | No retry. DLQ immediately, then continue                                                                                                                                                                                        |
| VALIDATION          | Invalid state transition, missing mandatory field                 | No retry. DLQ immediately                                                                                                                                                                                                       |
| TRANSIENT           | Timeout, database or downstream unavailable                       | Retry in place with full jitter: sleep = random(0, min(5 s, 100 ms x 2^n)), at most 5 attempts (TARGET). If a circuit breaker opens or errors persist across messages, pause the partitions and resume when healthy. Do not DLQ |
| TRANSIENT_EXHAUSTED | Same message fails all 5 attempts while the dependency is healthy | DLQ with error class TRANSIENT_EXHAUSTED                                                                                                                                                                                        |
| UNKNOWN             | Unclassified exception                                            | Treat as transient for 2 attempts, then DLQ                                                                                                                                                                                     |

## 3. Topology

- One DLQ per consuming service: `fraud.dlq.<service>`, 4 partitions, retention 30 days (ASSUMED). Ten services consume, so ten DLQs (listed in configs/kafka/topics.yaml and checked by the sizing script).
- The DLQ record keeps the original key and value bytes unchanged, so a replay uses the original schema id.
- DLQ topics have no schema of their own: they carry raw bytes plus headers.
- DLQs hold the same data as their source topics, including PII. Same encryption, same access control (on-call and SRE roles only), and no message bodies in logs.

## 4. Headers on a DLQ record

| Header                                              | Content                     |
| --------------------------------------------------- | --------------------------- |
| dlq.original.topic, .partition, .offset, .timestamp | Where the message came from |
| dlq.consumer.group                                  | Group that failed           |
| dlq.error.class                                     | One of the classes above    |
| dlq.error.message                                   | Sanitised message, no PII   |
| dlq.attempts                                        | Attempts made               |
| dlq.first.failure.ts                                | First failure time          |
| dlq.service.version                                 | Build that failed           |
| trace_id                                            | Original trace identifier   |

## 5. Per-consumer policy

| Consumer group                                                               | Ordering sensitive                            | Notes                                                                                                                                                         |
| ---------------------------------------------------------------------------- | --------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| graph-analysis.graph-updater                                                 | No (idempotent upserts with event timestamps) | After retries, DLQ and continue. Graph may stay stale for that card until replay                                                                              |
| graph-analysis.identity-updater                                              | Yes per customer (newest list wins)           | Same; the topic is keyed by customer                                                                                                                          |
| graph-analysis.label-updater                                                 | No                                            | Same                                                                                                                                                          |
| feature-store.realtime-features                                              | Mildly (counters use event time)              | Continue after DLQ; replay is safe if increments are idempotent per event_id                                                                                  |
| feature-store.profile-features                                               | No                                            | Continue                                                                                                                                                      |
| rule-engine.shadow-evaluator                                                 | No                                            | Shadow only, never affects decisions                                                                                                                          |
| rule-engine.history-archiver                                                 | No                                            | Continue; a gap in the archive is filled by replay from the topic within 7 days                                                                               |
| rule-engine.label-reader                                                     | No                                            | Continue; a label is an upsert by transaction_id                                                                                                              |
| customer-profile.profile-updater                                             | Yes per customer                              | Retries block only that partition; DLQ after exhaustion                                                                                                       |
| case-management.case-creator                                                 | No (alerts are independent)                   | DLQ plus P2: a missed alert is a missed case                                                                                                                  |
| case-management.communication-history                                        | No                                            | Continue                                                                                                                                                      |
| notification.dispatcher                                                      | No                                            | Dedupe by event_id before sending; replay never double-notifies                                                                                               |
| audit-compliance.audit-writer                                                | Yes (chain order)                             | Never skip silently: DLQ, write a gap marker referencing topic, partition and offset, alert P2, and append the late entry with a late_entry flag after repair |
| analytics.\*                                                                 | No                                            | Views can be rebuilt from topics                                                                                                                              |
| transaction-ingestion, rule-engine, risk-scoring reference-cache (broadcast) | No                                            | Keep last known good version; alert; do not apply a bad version                                                                                               |

## 6. Replay

1. Fix the cause (consumer bug or schema).
2. A replay tool reads the DLQ and republishes to the original topic with header replay=true and replayed_from set. Tier 1 DLQs need two approvers; every replay is written to fraud.audit.events.
3. Idempotent consumers drop duplicates by event_id.
4. Messages that cannot be fixed are recorded as discarded with a reason, never silently deleted.

## 7. Monitoring

| Signal                                                                 | Level                                |
| ---------------------------------------------------------------------- | ------------------------------------ |
| Any DLQ publish from a Tier 1 consumer                                 | P3                                   |
| DLQ rate above 10 per minute, or above 0.01% of consumed messages      | P2                                   |
| Any message in fraud.dlq.audit-compliance or fraud.dlq.case-management | P2                                   |
| Oldest DLQ message older than 24 hours                                 | P3                                   |
| Consumer paused by circuit breaker                                     | P2 if more than 5 minutes [PDF p.15] |

Alerts: `DeadLetters` (P2), `DeadLetterPresent` (P3) and `ConsumerPaused` (P2) in [alerts](../12-observability/alerts.md). They count the messages in the topics, so they also see a consumer that forgets to report. The share of 0.01% and the age of the oldest message need metrics of the consumers: dlq_messages_total{service, error_class}, consumer_retries_total{service}.

## 8. Prevention

- Producers register nothing at runtime: schemas are registered by CI only, so a producer cannot publish an unregistered shape.
- Contract tests per schema (Day 5 onward) and buf breaking-change checks (part 2).
- Consumers ignore unknown fields.
