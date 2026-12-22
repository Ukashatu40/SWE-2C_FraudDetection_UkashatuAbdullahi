# Kafka topic topology (Day 4)

Sources: pp.6-7, 30. Labels: [PDF], [ENH], ASSUMED, ESTIMATE. Sizing inputs live in configs/kafka/topics.yaml and are checked by samples/kafka-sizing/kafka_sizing.py. No figure here is MEASURED.

## 1. Conventions

- Names: lowercase, dot-separated, prefix fraud. (p.30 gives domain.entity.action; its own examples such as fraud.transactions.raw do not strictly follow it, so the examples are the convention used).
- Value format: Protobuf, subject `<topic>-value` (ADR-005).
- Keys: card_number_hash (HMAC, see persistence.md rule 4) for card-scoped topics; case_id, customer_hash, list_id and resource_id elsewhere.
- Every event carries event_id, occurred_at and trace identifiers in a common envelope (schemas, part 2).
- Production: replication factor 3, min.insync.replicas 2; development: replication factor 1 [PDF p.30]. Producers use acks=all and idempotence; unclean leader election is off.

## 2. Topics

| Topic                       | Record                   | Key              | Partitions | Retention                                      | Cleanup | Producer              | Consumer groups                                                                             |
| --------------------------- | ------------------------ | ---------------- | ---------: | ---------------------------------------------- | ------- | --------------------- | ------------------------------------------------------------------------------------------- |
| fraud.transactions.raw      | TransactionEvent         | card_number_hash |         32 | 30 days [PDF]                                  | delete  | transaction-ingestion | none in steady state (replay, forensics)                                                    |
| fraud.transactions.enriched | EnrichedTransactionEvent | card_number_hash |         32 | 7 days                                         | delete  | transaction-ingestion | graph-analysis.graph-updater, feature-store.realtime-features, rule-engine.shadow-evaluator, rule-engine.history-archiver |
| fraud.decisions             | RiskDecision             | card_number_hash |         32 | 14 days                                        | delete  | risk-scoring          | customer-profile.profile-updater, analytics.decision-views                                  |
| fraud.alerts                | RiskDecision             | card_number_hash |          4 | 14 days                                        | delete  | risk-scoring          | case-management.case-creator                                                                |
| fraud.rules.evaluations     | RuleEvaluationResult     | card_number_hash |          8 | 7 days                                         | delete  | rule-engine           | analytics.rule-effectiveness                                                                |
| fraud.ml.scores             | AnomalyScore             | card_number_hash |          8 | 7 days                                         | delete  | anomaly-detection     | analytics.model-performance                                                                 |
| fraud.graph.signals         | GraphSignals             | card_number_hash |          8 | 7 days                                         | delete  | graph-analysis        | analytics.graph-views                                                                       |
| fraud.cases.events          | CaseEvent                | case_id          |          4 | 90 days                                        | delete  | case-management       | customer-profile.profile-updater, graph-analysis.label-updater, rule-engine.label-reader, analytics.case-backlog      |
| fraud.notifications         | NotificationRequest      | card_number_hash |          4 | 7 days [PDF]                                   | delete  | case-management       | notification.dispatcher                                                                     |
| fraud.notifications.status  | NotificationStatus       | card_number_hash |          4 | 7 days                                         | delete  | notification          | case-management.communication-history                                                       |
| fraud.profiles.updates      | CustomerProfileUpdated   | customer_hash    |          4 | 7 days                                         | delete  | customer-profile      | feature-store.profile-features, graph-analysis.identity-updater                             |
| fraud.reference.updates     | ReferenceDataUpdated     | list_id          |          4 | compacted                                      | compact | reference-data        | broadcast: transaction-ingestion, rule-engine, risk-scoring                                 |
| fraud.audit.events          | AuditEvent               | resource_id      |          8 | infinite [PDF], 3 days on brokers, rest tiered | delete  | every service         | audit-compliance.audit-writer                                                               |

Plus 10 dead-letter topics, `fraud.dlq.<service>`, 4 partitions each (dlq-strategy.md). Totals: 23 topics, 192 partitions, 576 replicas at replication factor 3.

Names in the brief (p.6-7) map as: transactions.raw to fraud.transactions.raw, transactions.enriched to fraud.transactions.enriched, fraud.alerts and fraud.decisions unchanged, audit.events to fraud.audit.events, notifications.outbound to fraud.notifications. graph.updates is not used: graph-analysis consumes the enriched topic (p.34).

## 3. Partition sizing

Method: partitions = next power of two of the maximum of three needs.

1. Throughput: peak MB/s divided by 5 MB/s per partition (ASSUMED ceiling).
2. Consumer parallelism: peak rate x per-message processing time / concurrency / 0.5 target utilisation, for the slowest consumer group.
3. Floor: 8 for topics at or above 1,000 messages/s, otherwise 4.

Inputs: design peak 3,000 TPS and 24M transactions/day (ASSUMED); processing times are ESTIMATEs.

| Topic                                                                             | Driver                                 | Need |          Declared |
| --------------------------------------------------------------------------------- | -------------------------------------- | ---: | ----------------: |
| fraud.transactions.enriched                                                       | graph-analysis.graph-updater, 5 ms     |   30 |                32 |
| fraud.decisions                                                                   | customer-profile.profile-updater, 3 ms |   18 | 32 (co-partition) |
| fraud.transactions.raw                                                            | floor                                  |    8 | 32 (co-partition) |
| fraud.rules.evaluations, fraud.ml.scores, fraud.graph.signals, fraud.audit.events | floor for high-rate topics             |    8 |                 8 |
| the other seven                                                                   | floor                                  |    4 |                 4 |

Co-partition rule: raw, enriched and decisions share 32 partitions so a card maps to the same partition number across them, which Kafka Streams joins between these topics need.

Do not add partitions to a keyed topic in place. It changes which partition a key maps to and breaks per-card ordering during the transition. 32 already includes the 10x growth assumption; if more is ever needed, create a new topic and migrate.

Notification dispatch assumes 8 concurrent in-flight provider calls per partition. Without that, 100 ms provider calls would demand more partitions than the topic needs.

Cluster load at the design peak: about 56 MB/s produced, about 169 MB/s of broker writes with replication factor 3 (ESTIMATE). Day 14: 6 brokers kafka.m7g.xlarge per region, 2 per zone ([dr-plan.md](../13-dr/dr-plan.md), [cost model](../11-infrastructure/cost-model.md)).

## 4. Storage estimate (24M transactions/day, replication factor 3)

| Topic                       | GB/day | Retention |                                            Broker TB |
| --------------------------- | -----: | --------- | ---------------------------------------------------: |
| fraud.transactions.raw      |   36.0 | 30d       |                                                 3.24 |
| fraud.transactions.enriched |   72.0 | 7d        |                                                 1.51 |
| fraud.decisions             |   72.0 | 14d       |                                                 3.02 |
| fraud.alerts                |    0.7 | 14d       |                                                 0.03 |
| fraud.rules.evaluations     |   48.0 | 7d        |                                                 1.01 |
| fraud.ml.scores             |   36.0 | 7d        |                                                 0.76 |
| fraud.graph.signals         |   48.0 | 7d        |                                                 1.01 |
| fraud.cases.events          |    1.2 | 90d       |                                                 0.32 |
| fraud.notifications         |    0.7 | 7d        |                                                 0.02 |
| fraud.notifications.status  |    0.4 | 7d        |                                                 0.01 |
| fraud.profiles.updates      |    2.4 | 7d        |                                                 0.05 |
| fraud.reference.updates     |    0.0 | compacted |                                                 0.00 |
| fraud.audit.events          |  144.0 | 3d local  | 1.30 (plus about 52.6 TB per year in object storage) |
| Total, excluding DLQ        |        |           |                                                12.27 |

Infinite audit retention on broker disks would need about 158 TB per year at replication factor 3, so the design uses tiered storage to object storage. That adds a cost line for the CFO model and needs a Kafka version with tiered storage that is production-ready (verify before choosing the version).

## 5. Delivery, ordering and consumers

- Order: guaranteed per partition, so per card on card-keyed topics. No order across topics.
- Producers: the transactional outbox relay (ADR-005). Idempotent producer, acks=all.
- Consumers: at-least-once with idempotent handling keyed by event_id (inbox or natural idempotency). Offsets are committed after processing (auto-commit off).
- Kafka transactions (exactly-once) are used only inside Kafka Streams jobs (feature-store real-time tier, analytics), not across services.
- Rolling updates: cooperative sticky assignment and static membership (group.instance.id), so a restarted pod gets its partitions back without a full rebalance.
- Broadcast consumers (reference data): assign all partitions manually, seek to the beginning on start, keep no committed offsets. Keep the last known good version if a bad one arrives.
- Replay: reset by timestamp, or use a new consumer group for read models. Replayed events carry header replay=true. Consumers with side effects (notification) dedupe by event_id with a window at least as long as the topic retention (7 days).

## 6. Lag, backpressure, availability

- Lag target: under 1,000 messages per partition at steady state [PDF p.15]. P2 alert above 10,000 [PDF p.15]. Autoscaling on lag, maximum replicas equal to the partition count [PDF p.16].
- Lag has decision consequences. If graph-updater lags, the graph is staler than the 1-5 s window [PDF p.12]. Expose graph_update_lag_seconds and treat it as a degraded-signal input.
- Kafka does not sit on the decision path: outboxes absorb an outage. Outbox sizing for one hour at peak is about 11 million events per topic; about 49 GB for ingestion (4.5 KB per transaction) and about 97 GB for risk-scoring (9 KB per transaction including audit) (ESTIMATE). Alert on outbox age.
- Poison messages: see dlq-strategy.md.

## 7. Open items

- Schemas and envelope (Day 4 part 2).
- Closed on Day 10: [permissions](../../configs/kafka/acls.yaml) per service, generated from the topic list.
- MirrorMaker 2: decided on Day 14, all `fraud.*` topics with the same names and consumer offsets translated ([regions.yaml](../../configs/delivery/regions.yaml)).
- Kafka version, tiered storage, broker count: decided on Day 14, Amazon MSK with Kafka 4.1 (KRaft) and tiered storage, 6 brokers ([regions.yaml](../../configs/delivery/regions.yaml)).
- Client configuration (retry, timeouts) per service (Day 5 with the protos).
