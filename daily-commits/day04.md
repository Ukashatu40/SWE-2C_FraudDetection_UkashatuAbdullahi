# Day 4: Kafka Topic Design and Event Schema

Commit tag: Day04_Kafka_Design
Date: [fill]
Hours worked: [fill]

## Work done

- Kafka topology: 13 event topics plus 10 DLQs, partitions derived from sizing, retention, keys, consumer groups
- Sizing and topology checker (samples/kafka-sizing), tested against broken inputs
- Schema Registry configuration, compatibility levels, evolution rules
- DLQ strategy
- Protobuf schemas for 12 event records plus shared types (api-specs/protobuf), linted with buf
- Cross-check of schemas against topics, worked decision example, round-trip tests
- ADR-005

## Decisions

- Added fraud.graph.signals and four supporting topics
- Transitive compatibility levels (stricter than the brief)
- Dependency outages pause consumers instead of filling the DLQ
- Audit chain fields live in AuditRecord, not AuditEvent
- Shared types in fraud.common.v1, reused by Day 5 gRPC contracts

## Blockers and open questions

- Contact resolution for notifications (Day 6)
- Tiered storage support for infinite audit retention (Day 14)
- Where explanations are computed (Day 8)

## Next

- Day 5: OpenAPI 3.0 spec, gRPC protobuf services, gateway routing, auth documentation
