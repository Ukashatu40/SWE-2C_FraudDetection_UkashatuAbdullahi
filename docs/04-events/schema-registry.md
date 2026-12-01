# Schema Registry and schema evolution (Day 4)

Sources: p.30. Labels: [PDF], [ENH]. The configuration below has not been run against a live registry.

## 1. Registry

- Confluent Schema Registry as the reference ("or equivalent", p.30). Alternatives: Apicurio Registry, Karapace. Check licence terms in the cost model.
- Three instances behind a load balancer; `_schemas` topic with replication factor 3. Clients cache schema ids.
- Subject strategy: TopicNameStrategy, subject = `<topic>-value`. One record type per topic, so each topic evolves independently even when two topics share a record (fraud.decisions and fraud.alerts both carry RiskDecision).
- Prod producers set auto.register.schemas=false. Schemas are registered only by the CI pipeline after compatibility checks.

## 2. Compatibility

| Scope                    | Baseline [PDF] | Level used [ENH]    |
| ------------------------ | -------------- | ------------------- |
| Most subjects            | BACKWARD       | BACKWARD_TRANSITIVE |
| fraud.audit.events-value | FULL           | FULL_TRANSITIVE     |

Why transitive: plain BACKWARD only checks a new version against the previous one. A consumer reading a 30-day topic, or a read model rebuilt from history, may meet data written under any earlier version, so the new schema must read all of them. Audit data is kept indefinitely, so it needs the same guarantee in both directions.

## 3. Protobuf evolution rules

1. Add only new fields, with new field numbers. Never reuse or renumber a field.
2. Removed fields become `reserved` (number and name).
3. Never change a field's type. Introduce a new field and deprecate the old one.
4. Enums have a zero value named `*_UNSPECIFIED`; never remove values.
5. Use `optional` where presence matters (distinguishing 0 from unset). There are no required fields.
6. Consumers ignore unknown fields.

## 4. Versioning

- Compatible changes: a new subject version, same topic.
- Breaking change (should be rare): new topic with suffix .v2, dual publish during a migration window, then retire the old topic.
- Package name carries the major version (for example `fraud.events.v1`).

## 5. CI gates

| Gate                                            | Tool                                                          |
| ----------------------------------------------- | ------------------------------------------------------------- |
| Lint and breaking-change check on .proto files  | buf lint, buf breaking (part 2)                               |
| Registry compatibility check before registering | REST `POST /compatibility/subjects/<subject>/versions/latest` |
| Topic design consistency                        | samples/kafka-sizing/kafka_sizing.py                          |

## 6. Configuration

Reference file: configs/kafka/schema-registry.properties. Verify every key against the documentation for the version you deploy.

Setting per-subject levels (after the subject exists):

    curl -X PUT -H "Content-Type: application/vnd.schemaregistry.v1+json" \
      --data '{"compatibility": "FULL_TRANSITIVE"}' \
      http://schema-registry:8081/config/fraud.audit.events-value
