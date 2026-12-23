# Fallback of every service (generated)

Generated from configs/resilience/fallbacks.yaml by samples/ml/generate_ml_docs.py. Do not edit by hand. Source: p.25. The patterns behind it are in [netflix.md](netflix.md).

Percentages are SIMULATED, from the [decision study](../09-risk-scoring/decision-study.md). They compare situations and do not predict real detection rates. The alerts are in [the catalogue](../12-observability/alerts.md).

## On the decision path

| Service | Fallback | Effect on detection | Alert | Tested in the sample |
|---|---|---|---|---|
| transaction-ingestion | Fail closed. The gateway answers 503 and the channel may repeat the request with the same channel_reference. Other pods and availability zones take over. If the whole platform is down, the card network or the issuer decides with stand-in limits | No screening at all for transactions that the stand-in process approves | IngestionUnavailable (P1): more than 1% of requests fail for 1 minute 30 seconds | no |
| risk-scoring | Fail closed. Ingestion returns UNAVAILABLE after one retry. No other service may decide, because thresholds and margins would then exist twice | As for transaction-ingestion | RiskScoringUnavailable (P1): more than 1% of ComputeScore calls fail for 1 minute 15 seconds | no |
| rule-engine | Model and graph decide alone, with a stricter approval limit (20 instead of 200). Watchlists and blocking rules do not work | Fraud not approved 97.3% (normal 88.4%), declined 49.9% (normal 67.1%), genuine customers with a step-up 1.33% (normal 1.05%). Overall detection holds because of the stricter limit, but a listed card is no longer blocked for certain | RuleEngineFallback (P1): decision_degraded_total{reason=rules} above 1% of decisions for 2 minutes | yes |
| anomaly-detection | Rules-only scoring with a stricter approval limit (20 instead of 200) [PDF] | Fraud not approved 78.4% (normal 88.4%), declined 21.1% (normal 67.1%), genuine customers with a step-up 0.85% (normal 1.05%). New and quiet patterns pass. Almost nothing is declined automatically any more, so analysts and step-ups carry the load | ModelFallback (P1): decision_degraded_total{reason=ml} above 1% of decisions for 2 minutes | yes |
| graph-analysis | Proceed without graph signals and add a margin of 50 points [PDF]. The margin can cause a step-up or a review, never a decline | Fraud not approved 86.4% (normal 88.4%), declined 64.8% (normal 67.1%), genuine customers with a step-up 1.09% (normal 1.05%). Mainly low and slow fraud is declined less often (22 instead of 37 of 85 cases). The margin makes up for it with more step-ups | GraphFallback (P2): decision_degraded_total{reason=graph} above 1% of decisions for 5 minutes | yes |
| feature-store | Rules without windows are undecided. The model uses the population median for each lost input [PDF]. The approval limit becomes 20. Watchlists still work | Fraud not approved 46.8% (normal 88.4%), declined 25.0% (normal 67.1%), genuine customers with a step-up 0.81% (normal 1.05%). The largest loss of all services: every velocity signal is gone, and the median looks like a normal customer | FeatureStoreFallback (P1): service_calls_failed_total{call=GetFeatures} above 1% of calls for 2 minutes | yes |
| customer-profile | Ingestion sends a default profile and marks it. Amount rules are undecided, the model uses medians, the approval limit becomes 20 | Fraud not approved 94.8% (normal 88.4%), declined 44.6% (normal 67.1%), genuine customers with a step-up 1.07% (normal 1.05%). Amounts can no longer be compared with the habits of the cardholder | ProfileFallback (P2): more than 1% of transactions with a default profile for 5 minutes | yes |

## In the background

| Service | Fallback | Effect on detection | Alert | Tested in the sample |
|---|---|---|---|---|
| reference-data | Every service keeps its last copy and goes on. A new pod loads the last snapshot and is not ready without one | None at first. A new watchlist entry arrives late, which matters after a breach | ReferenceDataStale (P2): a copy is older than 1 hour, or older than 5 minutes for watchlists | no |
| case-management | Alerts wait in Kafka (14 days) and become cases later. Transactions in review stay on hold, and the limit of 4 hours [PDF p.12] will be missed if it takes long | Detection is unchanged. Review decisions are late, and labels arrive later | CaseBacklog (P2): the oldest alert without a case is older than 15 minutes | no |
| notification | Messages wait in Kafka and are sent later. Those older than their useful time are dropped and logged. A step-up is done by the channel and does not depend on this service | Detection is unchanged. Cardholders report wrong declines and unknown payments later | NotificationDelayed (P2): p95 time to send a decline message above 60 seconds for 5 minutes | no |
| audit-compliance | Events wait in Kafka, which keeps them without limit, and in the outbox of each producer. Decisions go on. The chain is built later without a gap | None. New entries cannot be queried for a while | AuditLag (P1): the newest chain entry is more than 10 minutes behind the topic | no |
| analytics | Dashboards show their last state with its time. Views are rebuilt from Kafka. Live alerts come from Prometheus and do not depend on it | None for decisions. Performance reports of rules and models are late, so a retraining trigger is late | AnalyticsStale (P3): a read model is older than three times its refresh period | no |

## Dependencies that are not services

| Dependency | Fallback | Effect on detection | Alert |
|---|---|---|---|
| Redis (features) | same as feature-store: it answers and marks every feature as missing | see above | FeatureStoreFallback |
| device-risk lookup (third party) | skipped after 15 ms; device inputs use medians, device rules are undecided | Fraud not approved 91.1% (normal 88.4%), declined 48.7% (normal 67.1%), genuine customers with a step-up 1.83% (normal 1.05%). | ModelInputsMissing |
| rule-engine and anomaly-detection together | every customer gets at least a step-up (score 200), even if the graph answers: most fraud has no link in the graph. Manual review of everything would need thousands of analysts | Fraud not approved 100.0% (normal 88.4%), declined 0.0% (normal 67.1%), genuine customers with a step-up 100.00% (normal 1.05%). | NoEngineAnswers |
| Kafka | decisions go on; events wait in the outbox | none | OutboxGrowing |
