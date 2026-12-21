# Rule monitoring (generated)

Generated from configs/rules/monitoring.yaml. Do not edit by hand. Source: pp.9, 32.

## What can be live and what cannot

The brief asks for real-time metrics per rule, including true and false positive rates. Trigger rate and latency are live. Whether an alert was right is known only when a case is closed or a chargeback arrives, 30 to 90 days later (pp.15, 17). These rates are therefore calculated daily and shown per label cohort (read model RM-RULE-EFFECTIVENESS in [cqrs-read-models.md](../04-events/cqrs-read-models.md)), next to the share of labels that have arrived.

| Metric | Live | Meaning | Prometheus expression |
|---|---|---|---|
| trigger_rate | yes | share of evaluations in which the rule triggers | `sum by (rule) (rate(rule_evaluation_seconds_count{mode="active",result="TRUE"}[15m])) / sum by (rule) (rate(rule_evaluation_seconds_count{mode="active"}[15m]))` |
| undecided_rate | yes | share without a decision because a value is missing | `sum by (rule) (rate(rule_evaluation_seconds_count{mode="active",result="UNKNOWN"}[15m])) / sum by (rule) (rate(rule_evaluation_seconds_count{mode="active"}[15m]))` |
| evaluation_latency_p99 | yes | cost of the rule, without reading its features | `histogram_quantile(0.99, sum by (rule, le) (rate(rule_evaluation_seconds_bucket[5m])))` |
| over_budget_rate | yes | evaluations longer than max_evaluation_time_ms | `sum by (rule) (rate(rule_over_budget_total[5m]))` |
| degraded_rate | yes | answers given without all features, for the whole engine | `sum(rate(rule_engine_degraded_total[5m]))` |
| shadow_dropped_rate | yes | shadow evaluations skipped under load | `sum(rate(rule_shadow_dropped_total[5m]))` |
| true_positive_rate | daily | precision: confirmed fraud among the transactions the rule flagged, by label cohort | analytics read model |
| false_positive_rate | daily | genuine transactions flagged, divided by all genuine transactions, by label cohort | analytics read model |
| detection_rate | daily | share of all confirmed fraud that the rule flagged, by label cohort | analytics read model |

## Alerts

Thresholds: ASSUMED; to be set from the first weeks of real data.

| Alert | Severity | Condition | Likely cause | First action |
|---|---|---|---|---|
| RuleTriggersFarMoreThanUsual | P2 | trigger_rate above 3 times the same hour of the last 7 days, for 15 minutes | an attack, or a broken input field | look at the matched values; roll back if the rule is wrong |
| RuleWentSilent | P3 | trigger_rate no trigger in 24 hours, although there were more than 10 a day in the last week | a renamed or missing field | compare undecided_rate and recent deployments |
| RuleUndecided | P3 | undecided_rate more than 20 points above its 7 day average, for 15 minutes | a lookup fails | check feature-store and enrichment |
| RuleSlow | P3 | evaluation_latency_p99 above 0.5 ms for 10 minutes | an expensive pattern | return the rule to its author |
| RuleEngineDegraded | P2 | degraded_rate more than 1% of evaluations for 5 minutes | feature-store or Redis is slow | follow the runbook FeatureStoreFallback |
| RulePrecisionDropped | P3 | true_positive_rate below half of its simulated value in two cohorts of 30 days and older | fraud moved on, or customers changed | simulate a new version, or deprecate the rule |

## Dashboard

One row per rule: trigger rate with its 7 day average, undecided rate, p99 latency, precision and false positive rate by cohort, simulated precision for comparison, version and mode. Grafana: row Rules of [Fraud Detection](../../configs/grafana/fraud-detection.json).
