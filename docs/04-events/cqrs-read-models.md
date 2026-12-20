# CQRS read models (generated)

Generated from configs/events/read-models.yaml by samples/event-model/generate_read_model_docs.py. Do not edit by hand.

## Engine and rules

- **Engine**: Kafka Streams embedded in the analytics service, exactly_once_v2, commit interval 1000 ms, sink flush 1000 ms.
- **State**: RocksDB with compacted changelog topics at replication factor 3.
- **Sinks**: Streams processing is exactly-once inside Kafka. Writes to the databases are at-least-once, so every sink is an idempotent upsert of a complete aggregate keyed by bucket and dimensions, never an increment. A replay rewrites the same values.
- **Late data**: Windows use event time. Records later than the window grace are dropped from the stream result and counted in late_records_dropped_total. The daily batch recomputes from the raw tables and corrects them.
- **Replay**: A stream read model is rebuilt by resetting its consumer group to the start of the topics, which covers the topic retention of 7 days. History older than that is rebuilt from the raw ingest tables, not from Kafka.

## Raw ingest tables

| Id | Topic | Events | Table | Retention (days) | Why |
|---|---|---|---|---:|---|
| ING-SCORES | fraud.ml.scores | ml_scored, challenger_scored | ml_scores_raw | 120 | champion and shadow challenger scores kept until labels mature (90 days) plus a margin of 30 days |
| ING-LABELS | fraud.cases.events | case_resolved, chargeback_outcome_received | fraud_labels | 400 | labels are the scarce asset: kept 13 months for retraining and cohort metrics (ASSUMED volume: about 1% of transactions alerted plus chargeback outcomes) |
| ING-ALERTS | fraud.alerts | fraud_alert_raised | alerts_raw | 400 | alert history for rule precision (ASSUMED 1% of transactions) |
| ING-RULEHITS | fraud.rules.evaluations | rule_evaluated | rule_hits_raw | 120 | only rule hits are stored, not every evaluation (ASSUMED 5% of transactions with 1.5 hits each) |

## RM-FRAUD-STATS: Real-time fraud statistics

Kind: stream. Owner: analytics. Refresh in the event model: continuous.

Purpose: Real-time decision statistics for the operations dashboard.

Query side: Time series of counts, amounts and scores per market, channel and action, for the last 24 hours with drill-down, read from the analytics service.

Limit to know: These are decision rates (approve, review, decline), not confirmed fraud rates: confirmed fraud is only known after labels mature, so the fraud rate with labels is a batch output of RM-MODEL-PERFORMANCE.

### Topology

| Node | Op | Inputs | Detail |
|---|---|---|---|
| n1 | source |  | fraud.decisions: risk_decision_made |
| n2 | rekey | n1 | key = market, channel, action (logical attributes of the decision event, bound to proto fields in the service design) |
| n3 | window | n2 | tumbling 60 s, grace 10 s |
| n4 | aggregate | n3 | count, sum of amount, sum of score, maximum score |
| n5 | sink | n4 | timescaledb.fraud_stats_1m. upsert on bucket_start, market, channel, action; continuous aggregates for 1 hour and 1 day |

### Outputs and staleness

| Output | Class | Emit | Derived lower bound | Declared maximum |
|---|---|---|---:|---:|
| Decision statistics per minute | continuous | on_update | 2 s | 5 s |

Rebuild: Reset the consumer group (7 days of decisions). Older buckets are kept in the table and in its continuous aggregates.

Diagram: diagrams/cqrs/RM-FRAUD-STATS.md

## RM-GEO-HEATMAP: Geographic heat map

Kind: stream. Owner: analytics. Refresh in the event model: every minute.

Purpose: Geographic heat map of declined and reviewed transactions.

Query side: Counts and average score per geohash cell and action for a chosen interval, summed from 1 minute cells at query time.

Limit to know: A decision whose enriched event is missing (degraded enrichment) has no location and is counted in geo_join_miss_total, so the map under-reports degraded periods.

### Topology

| Node | Op | Inputs | Detail |
|---|---|---|---|
| n1 | source |  | fraud.decisions: risk_decision_made |
| n2 | source |  | fraud.transactions.enriched: transaction_enriched |
| n3 | rekey | n1 | key = transaction_id (internal repartition topic) |
| n4 | rekey | n2 | key = transaction_id (internal repartition topic) |
| n5 | join | n3, n4 | inner within 5 s, grace 5 s. stream-stream join of a decision with its enriched transaction |
| n6 | map | n5 | geohash of precision 4 (about 39 km by 20 km) of the transaction location, keep action and score |
| n7 | window | n6 | tumbling 60 s, grace 10 s |
| n8 | aggregate | n7 | count and sum of score per cell and action |
| n9 | sink | n8 | timescaledb.geo_cells_1m. upsert on bucket_start, cell, action |

### Outputs and staleness

| Output | Class | Emit | Derived lower bound | Declared maximum |
|---|---|---|---:|---:|
| Geographic cells per minute | minute | on_window_close | 77 s | 90 s |

Rebuild: Reset both consumer groups (7 days). The join state is rebuilt from the repartition topics.

Diagram: diagrams/cqrs/RM-GEO-HEATMAP.md

## RM-RULE-EFFECTIVENESS: Rule effectiveness

Kind: stream_and_batch. Owner: analytics. Refresh in the event model: continuous.

Purpose: How often each rule fires, and how good the rule is once outcomes are known.

Query side: Per rule and version: evaluations, hits, hit rate (continuous), and alerted, confirmed fraud, false positives, precision and false positive rate by label cohort (daily).

Limit to know: Only the counters are continuous. Anything that needs a label is daily because case outcomes take hours to days and chargeback outcomes take 30 to 90 days, which no 7 day topic can join in a stream. The brief asks for a real-time view of both [PDF pp.15, 31]; the two cannot hold together.

### Topology

| Node | Op | Inputs | Detail |
|---|---|---|---|
| n1 | source |  | fraud.rules.evaluations: rule_evaluated |
| n2 | flatmap | n1 | one record per rule evaluated: rule_id, rule_version, hit |
| n3 | window | n2 | tumbling 3600 s, grace 60 s |
| n4 | aggregate | n3 | evaluations and hits per rule and version |
| n5 | sink | n4 | timescaledb.rule_stats_1h. upsert on bucket_start, rule_id, rule_version |
| n6 | batch |  | daily 02:00 UTC, reads ING-RULEHITS, ING-ALERTS, ING-LABELS. join hits to alerts to case outcomes and chargeback outcomes by transaction_id; precision and false positive rate per rule and version by label cohort (7, 30, 60, 90 days) |
| n7 | sink | n6 | timescaledb.rule_effectiveness_daily. upsert on day, rule_id, rule_version, cohort |

### Outputs and staleness

| Output | Class | Emit | Derived lower bound | Declared maximum |
|---|---|---|---:|---:|
| Rule hit counters | continuous | on_update | 2 s | 5 s |
| Rule precision and false positive rate by cohort | daily | batch | 93601 s | 27 h |

Rebuild: Counters: reset the consumer group. Daily table: rerun the batch for any day; the raw ingest tables hold the history.

Diagram: diagrams/cqrs/RM-RULE-EFFECTIVENESS.md

## RM-MODEL-PERFORMANCE: Model performance

Kind: batch. Owner: analytics. Refresh in the event model: daily.

Purpose: Champion and challenger performance against matured labels, and drift.

Query side: AUC, precision and recall at the active threshold, score distribution and PSI per model version, role and label cohort; champion versus challenger after the shadow period.

Limit to know: Performance for the most recent days is provisional because labels are incomplete. Every value carries its cohort age, and only cohorts of 30 days and older are used for promotion decisions (docs/07-ml/champion-challenger.md).

### Topology

| Node | Op | Inputs | Detail |
|---|---|---|---|
| n1 | batch |  | daily 03:00 UTC, reads ING-SCORES, ING-LABELS. join scores to labels by transaction_id; metrics by model_version, role and cohort; emits model_performance_computed |
| n2 | sink | n1 | timescaledb.model_performance_daily. upsert on day, model_version, role, cohort |
| n3 | batch |  | daily 04:00 UTC, reads ING-SCORES, ING-LABELS. for each challenger that has completed its 7 day shadow period, compare with the champion on the same transactions; emits challenger_evaluation_completed |
| n4 | sink | n3 | timescaledb.model_comparison. upsert on challenger_version, champion_version, evaluated_on |

### Outputs and staleness

| Output | Class | Emit | Derived lower bound | Declared maximum |
|---|---|---|---:|---:|
| Model performance by cohort | daily | batch | 93601 s | 27 h |
| Challenger versus champion | daily | batch | 90001 s | 26 h |

Rebuild: Rerun the batch for any day from the raw tables.

Diagram: diagrams/cqrs/RM-MODEL-PERFORMANCE.md

## RM-CASE-BACKLOG: Case management backlog

Kind: stream. Owner: analytics. Refresh in the event model: continuous.

Purpose: Open cases by priority, by analyst and by age, the average resolution time, and cases past the 4 hour review SLA [PDF pp.12, 31].

Query side: Counts per status, priority and analyst; counts per age bucket with the number of SLA breaches; average resolution time per priority and hour.

Limit to know: Relies on fraud.cases.events being keyed by case_id so that all events of a case are in one partition and arrive in order. Resolution time is resolved_at minus created_at from the case state.

### Topology

| Node | Op | Inputs | Detail |
|---|---|---|---|
| n1 | source |  | fraud.cases.events: case_created, case_assigned, case_escalated, case_resolved, case_reopened, case_cancelled |
| n2 | table | n1 | case_state keyed by case_id: status, priority, assignee, created_at (state store case-state) |
| n3 | aggregate | n2 | count per status, priority and assignee with an adder and a subtractor, so an update moves a case between groups |
| n4 | sink | n3 | postgres.case_backlog_counts. upsert on status, priority, assignee |
| n5 | punctuate | n2 | recompute age buckets (under 1 hour, 1 to 4 hours, over 4 hours) and SLA breaches from the state store, because age changes without events |
| n6 | sink | n5 | postgres.case_backlog_age. upsert on age_bucket, priority |
| n7 | filter | n1 | case_resolved events only |
| n8 | map | n7, n2 | stream-table lookup of priority and created_at in case_state by case_id; resolution time = resolved_at minus created_at |
| n9 | window | n8 | tumbling 3600 s, grace 60 s |
| n10 | aggregate | n9 | count and sum of resolution time per priority, so the average is sum divided by count at query time |
| n11 | sink | n10 | postgres.case_resolution_time_1h. upsert on bucket_start, priority |

### Outputs and staleness

| Output | Class | Emit | Derived lower bound | Declared maximum |
|---|---|---|---:|---:|
| Backlog counts by priority and analyst | continuous | on_update | 2 s | 5 s |
| Age buckets and SLA breaches | minute | periodic | 62 s | 90 s |
| Average resolution time | continuous | on_update | 2 s | 5 s |

Rebuild: Reset the consumer group; the case_state table is rebuilt from 7 days of case events. Cases older than 7 days that are still open are loaded once from the case-management database.

Diagram: diagrams/cqrs/RM-CASE-BACKLOG.md

## RM-CASE-TIMELINE: Case investigation timeline

Kind: in_service_projection. Owner: case-management. Refresh in the event model: continuous.

Purpose: The investigation timeline an analyst sees on a case, including customer communications.

Query side: All timeline entries of one case in time order.

Limit to know: Built inside case-management. Its own events are written in the same transaction as the state change. Alerts and notification statuses arrive from Kafka and are deduplicated by event_id.

### Topology

| Node | Op | Inputs | Detail |
|---|---|---|---|
| n1 | local |  | events of the case, card action, chargeback and saga aggregates, appended in the same transaction |
| n2 | source |  | fraud.alerts: fraud_alert_raised |
| n3 | source |  | fraud.notifications.status: notification_sent, notification_delivered, notification_failed |
| n4 | sink | n1, n2, n3 | postgres.case_timeline. append-only (case_id, occurred_at, kind, event, actor, details); unique on event_id |

### Outputs and staleness

| Output | Class | Emit | Derived lower bound | Declared maximum |
|---|---|---|---:|---:|
| Case timeline | continuous | local_commit | 2 s | 5 s |

Rebuild: The table is the history and is never rebuilt from Kafka. It is part of the case database backup.

Diagram: diagrams/cqrs/RM-CASE-TIMELINE.md
