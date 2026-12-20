# ADR-010: Velocity counters are recorded in feature-store during the decision

Status: Accepted (Day 7)
Related: ADR-004 (critical path), CR-02 in configs/events/read-models.yaml, brief pp.6, 9, 24, 33

## Context

Velocity rules must see a burst while it happens. The Day 6 design updated the counters from Kafka with up to 2 seconds of delay, and let the rule engine keep its own counter for that gap. An automated attack sends many transactions within 2 seconds. Two counters for one fact also drift apart, and the model (Day 8) needs the same values.

## Decision

1. feature-store owns every window. No other service counts.
2. GetFeatures records the transaction and reads its windows in one atomic step when `record_transaction` is set. The answer includes the transaction itself.
3. rule-engine and anomaly-detection both set it. They run in parallel, and whichever call arrives first records. Recording is idempotent by transaction_id.
4. A window is a Redis sorted set per entity, scored by receive time, with a maximum length and an expiry.
5. All keys of one entity share a cluster slot. There is one script call per entity, not one for the whole transaction.
6. The Kafka consumer PO-FEATURES stays as repair path. It records transactions whose call failed, and changes nothing otherwise.

## Alternatives considered

| Option | Why not |
|---|---|
| Counters in the memory of the rule engine | wrong as soon as there are two pods, and lost at every restart |
| Update from Kafka only | blind for up to 2 seconds, which is when an attack runs |
| INCR on fixed time buckets | cheaper, but counts twice on a retry and is inexact at bucket borders: 5 transactions before and 5 after a border look like 5, not 10 |
| One script for all entities | not possible in a Redis cluster, where a script must stay in one slot |

## Consequences

- A read has become a write. feature-store must be as available as the decision path; without it, velocity rules are undecided and the result is degraded.
- Declined transactions count too. This is intended: failed attempts are part of an attack.
- The calls for card, device and merchant are not atomic together. Each window is correct by itself.
- Cost grows with the length of a window. The caps bound it: a card keeps at most 500 entries.

## Validation

RedisFeatureRepositoryTest compares the script with the plain Java definition on 10,000 random steps, with repeated and late transactions, and checks 50 simultaneous calls for one transaction and the cluster slots.
