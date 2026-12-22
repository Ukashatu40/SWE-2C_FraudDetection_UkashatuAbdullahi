# ADR-005: Event format, registry and delivery semantics

- Status: Accepted (Day 4). Confirmed by the Protobuf schemas of Day 4 and the outbox built on Day 10
- Date: 2026-11-30
- Source: [PDF] Avro or Protobuf with a Schema Registry (p.30); [ENH] the choices below.

## Context

The brief allows Avro or Protobuf for events and requires a registry, a DLQ and backward-compatible evolution. The gRPC contracts on Day 5 are Protobuf.

## Options considered

| Option      | For                                                                                                                                                | Against                                                             |
| ----------- | -------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------- |
| Protobuf    | Same language as the gRPC contracts; one toolchain (buf lint and breaking checks, named in Part E); compact; field numbers make evolution explicit | No required fields; discipline needed on field numbers and defaults |
| Avro        | Kafka-native; defaults are central to its resolution rules                                                                                         | Second schema language and toolchain next to Protobuf               |
| JSON Schema | Human-readable                                                                                                                                     | Larger payloads; weaker evolution guarantees                        |

## Decision

- Protobuf for all event values, registered in Schema Registry with TopicNameStrategy.
- Delivery: transactional outbox plus idempotent producer (acks=all) on the producer side; at-least-once with idempotent consumers keyed by event_id on the consumer side; Kafka transactions only inside Kafka Streams jobs.
- Compatibility: transitive variants (BACKWARD_TRANSITIVE, and FULL_TRANSITIVE for audit).
- Prod schemas are registered by CI only.

## Consequences

- Every service that emits events needs an outbox and an inbox or natural idempotency.
- Stricter compatibility checks mean some changes need a new field rather than a modified one.
- The registry is a dependency of producers and consumers at startup and on schema cache misses. It needs high availability.

## How this will be validated

- buf lint and breaking checks (part 2).
- kafka_sizing.py checks topology and compatibility coverage on every change.
- Fault tests later: consumer killed mid-batch must not lose or double-apply an event.
