# Event schemas (Day 4)

Sources: p.30 (nine event types, versioning, registry, DLQ), p.13 (explanation content), p.26 (audit fields). Labels: [PDF], [ENH]. Schemas live in api-specs/protobuf/fraud/ and are registered in Schema Registry (docs/04-events/schema-registry.md).

## 1. Layout

| Package         | Directory        | Content                                                                                              |
| --------------- | ---------------- | ---------------------------------------------------------------------------------------------------- |
| fraud.common.v1 | fraud/common/v1/ | Shared types: Money, enums, TransactionCore, EnrichedTransaction. Reused by the Day 5 gRPC contracts |
| fraud.events.v1 | fraud/events/v1/ | EventHeader and one record per topic                                                                 |

## 2. Records and topics

| Record                   | Required by brief | Topic                            |
| ------------------------ | ----------------- | -------------------------------- |
| TransactionEvent         | [PDF]             | fraud.transactions.raw           |
| EnrichedTransactionEvent | [PDF]             | fraud.transactions.enriched      |
| RuleEvaluationResult     | [PDF]             | fraud.rules.evaluations          |
| AnomalyScore             | [PDF]             | fraud.ml.scores                  |
| GraphSignals             | [PDF]             | fraud.graph.signals              |
| RiskDecision             | [PDF]             | fraud.decisions and fraud.alerts |
| CaseEvent                | [PDF]             | fraud.cases.events               |
| NotificationRequest      | [PDF]             | fraud.notifications              |
| AuditEvent               | [PDF]             | fraud.audit.events               |
| NotificationStatus       | [ENH]             | fraud.notifications.status       |
| CustomerProfileUpdated   | [ENH]             | fraud.profiles.updates           |
| ReferenceDataUpdated     | [ENH]             | fraud.reference.updates          |

AuditRecord is the stored form of an audit entry and is not published to Kafka.

## 3. Conventions

- Field 1 of every event is `header` (EventHeader): event_id (idempotency key), event_type, occurred_at, producer, producer_version, trace_id, correlation_id, causation_id, market.
- Money is an integer in minor units plus an ISO 4217 currency. No floating point money.
- No PAN anywhere. card_number_hash is an HMAC (persistence.md rule 4). The raw IP address appears only on TransactionEvent (30-day topic, encrypted at rest). Later events carry ip_hash and geolocation.
- Pseudonymous identifiers are tagged [PSEUDONYM] in comments. They are the source of the [data map](../10-security/compliance.md).
- Every enum starts with an UNSPECIFIED zero value. `optional` is used where absence differs from zero.
- Rule results list only triggered and shadow rules; the count of evaluated rules is a separate field, which bounds message size with 500+ rules.

## 4. Audit schema against the brief (p.26)

| Brief field                | Where                                                                       |
| -------------------------- | --------------------------------------------------------------------------- |
| event_type                 | AuditEvent.event_type                                                       |
| timestamp                  | AuditEvent.timestamp                                                        |
| actor_id, actor_role       | AuditEvent.actor_id, actor_role                                             |
| resource_type, resource_id | AuditEvent.resource_type, resource_id                                       |
| action                     | AuditEvent.action                                                           |
| before_state, after_state  | AuditEvent.before_state, after_state                                        |
| justification              | AuditEvent.justification                                                    |
| trace_id                   | AuditEvent.header.trace_id                                                  |
| hash, previous_hash        | AuditRecord.hash, previous_hash, assigned by audit-compliance when appended |

Added: jurisdiction and subject_refs (retention and pseudonymisation per jurisdiction), payload_digest (producer-side integrity), sequence_number, chain_id and late_entry on AuditRecord.

## 5. Example size check

Worked examples built by samples/event-contracts/event_roundtrip.py. Sizes are MEASURED for these minimal examples only. Assumed sizes are from configs/kafka/topics.yaml.

| Record                   | Example bytes | Assumed KB |
| ------------------------ | ------------: | ---------: |
| TransactionEvent         |           461 |        1.5 |
| EnrichedTransactionEvent |           788 |        3.0 |
| RuleEvaluationResult     |           485 |        2.0 |
| AnomalyScore             |           524 |        1.5 |
| GraphSignals             |           455 |        2.0 |
| RiskDecision             |         1,223 |        3.0 |
| CaseEvent                |           345 |        1.0 |
| NotificationRequest      |           469 |        1.0 |
| NotificationStatus       |           254 |        0.5 |
| AuditEvent               |           459 |        6.0 |
| CustomerProfileUpdated   |           433 |        1.0 |
| ReferenceDataUpdated     |           290 |       20.0 |

The examples are small because they carry two rules and one relationship. A decision with many triggered rules, and an audit event holding full decision inputs, will be larger. The assumptions stay as conservative upper estimates; re-check them if real data ever exists.

## 6. Worked decision example (RiskDecision, protobuf JSON)

Weighted linear scoring: 0.4 x 520 + 0.3 x 640 + 0.3 x 760 = 628, which falls in the manual review band (600 to 799). Rule IDs and names are illustrative; the real catalogue is Day 7.

```json
{
  "header": {
    "event_id": "118f7bfc3b9f9f9418ce3b61e2c27f53",
    "event_type": "risk_decision_made",
    "occurred_at": "2026-11-30T10:15:30Z",
    "producer": "risk-scoring",
    "producer_version": "0.1.0",
    "trace_id": "4bf92f3577b34da6a3ce929d0e0e4736",
    "correlation_id": "7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e",
    "market": "IN"
  },
  "transaction_id": "7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e",
  "card_number_hash": "cc1881fa81ac3492474b10407703190689aec0021501ccf05fdc7bf2c0158bf2",
  "risk_score": 628,
  "action": "DECISION_ACTION_MANUAL_REVIEW",
  "strategy": "AGGREGATION_STRATEGY_WEIGHTED_LINEAR",
  "contributions": [
    {
      "engine": "ENGINE_RULES",
      "score": 520,
      "weight": 0.4,
      "weighted_contribution": 208,
      "available": true
    },
    {
      "engine": "ENGINE_ML",
      "score": 640,
      "weight": 0.3,
      "weighted_contribution": 192,
      "available": true
    },
    {
      "engine": "ENGINE_GRAPH",
      "score": 760,
      "weight": 0.3,
      "weighted_contribution": 228,
      "available": true
    }
  ],
  "reason_codes": [
    "VELOCITY_BURST",
    "NEW_DEVICE_HIGH_AMOUNT",
    "DEVICE_LINKED_TO_FRAUD"
  ],
  "threshold_profile_id": "IN-ECOM-PLATINUM-v3",
  "market": "IN",
  "channel": "CHANNEL_ECOMMERCE",
  "card_product": "PLATINUM",
  "triggered_rules": [
    {
      "rule_id": "VEL-001",
      "rule_version": 3,
      "rule_name": "More than 5 transactions in 10 minutes",
      "triggered": true,
      "severity": "SEVERITY_HIGH",
      "action": "RULE_ACTION_TYPE_SCORE_ADJUST",
      "score_delta": 250,
      "matched_values": { "txn_count_10m": "6" },
      "eval_micros": 310
    },
    {
      "rule_id": "DEV-001",
      "rule_version": 2,
      "rule_name": "New device with amount far above average",
      "triggered": true,
      "severity": "SEVERITY_HIGH",
      "action": "RULE_ACTION_TYPE_STEP_UP_AUTH",
      "score_delta": 270,
      "matched_values": { "is_new_device": "true", "amount_zscore_90d": "4.8" },
      "eval_micros": 280
    }
  ],
  "top_features": [
    {
      "feature_name": "amount_zscore_90d",
      "feature_value": "4.8",
      "contribution": 0.21
    },
    {
      "feature_name": "is_new_device",
      "feature_value": "true",
      "contribution": 0.17
    },
    {
      "feature_name": "txn_count_10m",
      "feature_value": "6",
      "contribution": 0.14
    },
    { "feature_name": "is_vpn", "feature_value": "true", "contribution": 0.08 },
    {
      "feature_name": "mcc_first_time",
      "feature_value": "true",
      "contribution": 0.05
    }
  ],
  "graph_relationships": [
    {
      "from_type": "Card",
      "relationship": "SHARED_DEVICE",
      "to_type": "Card",
      "to_ref_hash": "3958135e8f64bb1de2d30a1737a1150a680901df05490bc022679bcb80c7d406"
    }
  ],
  "hops_to_known_fraud": 2,
  "community_suspicion_score": 0.71,
  "model_version": "12",
  "rule_set_version": "2026-11-29.4",
  "decision_latency_micros": 41000,
  "decided_at": "2026-11-30T10:15:30Z",
  "explanation_text": "Score 628 of 1000, manual review. Weighted linear: rules 520 (weight 0.40), ML 640 (0.30), graph 760 (0.30). Rules VEL-001 and DEV-001 triggered. Top ML features: amount_zscore_90d, is_new_device, txn_count_10m. The card is two hops from a confirmed-fraud card through a shared device."
}
```

## 7. Validation evidence (run on the author's sandbox, not on a Kafka cluster)

| Check                                                                              | Result                                                                                                                                                                                    |
| ---------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| buf lint 1.75.0, STANDARD rules                                                    | Pass                                                                                                                                                                                      |
| protoc compile of all 10 files                                                     | Pass                                                                                                                                                                                      |
| Cross-check of 13 topics against 12 records, header at field 1, key fields present | Pass after a fix: the first run found card_number_hash missing from NotificationRequest and NotificationStatus                                                                            |
| Round trip of 12 examples; decision arithmetic and band                            | Pass                                                                                                                                                                                      |
| Negative tests                                                                     | Renumbering a field is reported by buf breaking; adding a field with a new number is accepted; an unprefixed enum value fails lint; a topic naming a missing record fails the cross-check |

Not tested: registration in a live Schema Registry; any Kafka broker.

## 8. Open items

- How notification resolves a contact point from recipient_ref (Day 6).
- Closed on Day 8: the top 5 feature contributions are computed in anomaly-detection during the request ([ADR-014](../adr/ADR-014-ensemble-and-explanation.md)).
- Protobuf subjects that import other files need those files registered first and passed as schema references. CI must register common.proto and envelope.proto before the dependent subjects.
- EventHeader.market and TransactionCore.market overlap; decide whether to keep both (Day 5).
- Closed on Day 10: the audit event of a decision embeds the enriched input. It holds hashes and no contact data. A reference would point to a store that deletes after 13 months, and the decision could not be explained after that.
