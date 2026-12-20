# Rule engine design (Day 7)

Source: pp.9, 32. The running code is in [samples/platform](../../samples/platform/README.md).

| Question | Document |
|---|---|
| Which rules exist | [Rule catalogue](rule-catalogue.md), generated |
| How a rule is approved and changed | [Lifecycle and versions](lifecycle-and-versions.md), [state machine](../../diagrams/rules/lifecycle.md) |
| How a rule is tested before use | [Simulation](simulation.md), [backtest report](backtest-report.md), [shadow mode](shadow-mode.md) |
| How a rule is watched | [Monitoring](monitoring.md), generated |

## 1. From definition to decision

1. An analyst writes a rule as YAML, or in the management UI, which sends the same structure through CreateRule.
2. The JSON Schema checks its form. The compiler checks its meaning: known fields, matching types, registered windows, valid patterns.
3. The compiled rule joins a rule set. Evaluation never parses anything.
4. For each transaction the engine asks feature-store for exactly the windows the rule set needs, in one call.
5. Rules run in priority order. The result lists every triggered rule with the values that made it trigger, which is what the explanation on p.12 needs.

## 2. Rule schema

Files: [rule.schema.json](../../configs/rules/rule.schema.json), [fields.yaml](../../configs/rules/fields.yaml), [windows.yaml](../../configs/features/windows.yaml).

| Requirement [PDF p.32] | In the schema |
|---|---|
| Condition: field, operator, value | comparison with 10 operators. `value_from` compares two fields |
| temporal_window: count, sum, avg, max, min | `temporal_window` with aggregate, duration and optional `distinct` |
| AND, OR, NOT, unlimited nesting | recursive definition; a test nests 100 levels |
| 5 entity scopes | `entity_scope`; it selects the window stream |
| 5 actions with parameters | delta, channel and template, method |
| Metadata | all fields are required except `expiry_date` and `tags` |
| max_evaluation_time_ms | required, at most 5 ms |
| Chaining (p.9) | field `rules.<id>.triggered`. The other rule must run earlier, so a cycle cannot be written |
| Extensible (p.9) | a new field is one line in fields.yaml and one resolver. A test fails when one is missing |

## 3. Decisions

**Missing values.** A comparison with a missing value is unknown, and NOT unknown stays unknown. A rule triggers only when its condition is true. With plain two-valued logic, `NOT (device is known)` would trigger for every customer when the device lookup fails. The response separates two cases: a value that does not exist (first transaction of a card) is normal, a value that could not be read sets `degraded`, and risk-scoring applies its safety margin.

**Windows.** Sliding windows are kept in feature-store and updated in the same call that reads them ([ADR-010](../adr/ADR-010-velocity-counters-at-decision-time.md)). They are measured on the time we received the transaction. A terminal with a wrong or manipulated clock cannot move its transactions out of a window.

**Only registered windows.** A rule with a new window needs an entry in windows.yaml first, and the window needs time to fill. This costs flexibility. In return no analyst can create an expensive counter by accident, and no rule starts on an empty window without anyone noticing.

**Few rules block.** Only WL-001 (confirmed compromised card) and GEO-002 (ATM in 3 countries within an hour) block on their own. They describe situations without an innocent explanation. The other rules add score or ask for a step-up, so a rule with a bad threshold annoys customers but does not refuse them.

**Regular expressions** run on RE2J, whose running time is linear in the input. With java.util.regex one unlucky pattern could stall a decision thread.

**Time limits.** Java cannot stop a running comparison safely, so the limit per rule is measured and reported, not enforced by force. The limit for the whole evaluation (5 ms) is enforced between rules. Conditions do no I/O and cannot loop, so a single rule cannot run away.

## 4. Scaling

| Part | How it grows | Limit |
|---|---|---|
| rule-engine | no state, add pods | feature-store |
| feature-store pods | no state, add pods | Redis |
| Redis | cluster mode; all keys of an entity share a hash tag, so one script call stays on one shard | one very busy entity stays on one shard |
| Window memory | each stream has a maximum length per entity and expires | caps in windows.yaml |

The busy-entity limit matters for large merchants. Only small e-commerce payments are kept per merchant, with a cap of 1,000, so an ordinary sale at a large merchant writes nothing. A merchant that sells only very small items remains a hot key; it would need sampling.

## 5. Measured

MEASURED on 2026-12-20 on one laptop (Intel i9-9880H, 16 logical CPUs, macOS, Java 25, Redis 8 in Docker). One caller, no other load from this project. These are not production figures.

| What | p50 | p99 | Target |
|---|---:|---:|---:|
| Evaluate, end to end over local gRPC with feature-store and Redis, 3 runs of 5,000 calls | 1.8 to 2.0 ms | 4.6 to 5.1 ms | 20 ms p99 |
| Rules only, inside the service | 0.03 ms | 0.09 ms | 5 ms |
| Evaluator benchmark, nothing triggers | 0.0019 ms | 0.0033 ms | |
| Evaluator benchmark, many rules trigger | 0.0081 ms | 0.027 ms | |

The slowest one in a thousand took 9 to 18 ms. 1 to 5 of 5,000 calls missed the 10 ms deadline of feature-store and were answered as degraded, which is the intended behaviour. Behaviour under concurrent load is not measured yet. That follows with the end-to-end flow. Reproduce with `smoke.sh` and `benchmark.sh` in samples/platform.

## 6. Known limits

- GEO-001 uses country centroids. It cannot see impossible travel inside one country, and a border town can look far away. Neighbouring countries are exempt for that reason.
- A backtest cannot evaluate a window that was not registered at the time, unless the raw history covers it (see [simulation](simulation.md)).
- Thresholds are starting values. In the synthetic backtest VEL-002, AMT-003 and MCC-001 produce most false positives and are the first candidates for tuning with real data.
