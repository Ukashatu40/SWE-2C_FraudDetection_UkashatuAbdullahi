# Champion and challenger

Source: p.33. Criteria: [champion-challenger.yaml](../../configs/ml/champion-challenger.yaml). Roles: [deployment.yaml](../../configs/ml/deployment.yaml).

## How it works

- The champion decides. Challengers get exactly the same input after the answer was sent. Their score never leaves the service as part of a decision.
- Both scores go to fraud.ml.scores with their role. RM-MODEL-PERFORMANCE joins them to labels by transaction. This is a paired comparison: the same transactions, no customer groups.
- At most two challengers at a time, because each needs about as much CPU as the champion without SHAP.

## Seven days are not enough for a verdict

| After | Known | Decision |
|---|---|---|
| 7 days [PDF minimum] | alert volume, latency, disagreement with the champion | stop a bad challenger |
| About 37 days | the first 7 days with labels of 30 days | promote or reject |
| 97 days | complete labels | confirm, or roll back |

The brief asks for at least 7 days. The labels decide how long it really takes. A shorter way exists for emergencies: the risk-director can promote on analyst decisions only, with a date for the repeat.

## Criteria for a promotion

All must hold, on the same transactions:

| Criterion | Limit |
|---|---|
| PR AUC | lower end of the 95% interval at most 0.005 below the champion |
| Fraud found with the same number of alerts | at most 1 point lower |
| Each market and channel with 50 or more frauds | at most 5 points lower |
| Alerts | at most 10% more |
| Calibration | error at most 0.05 in every band |
| Latency | p99 at most 8 ms |
| Benefit | better in one of the first three, easier to explain, or needed for a regulator |

PR AUC is used instead of ROC AUC. With 1 fraud in 1,000 payments, ROC AUC looks good even when most alerts are wrong.

The risk-director approves. The person who trained the model cannot.

## Example with the two packages

| | 2026.12.1 (champion) | 2026.12.2 (challenger) |
|---|---:|---:|
| Change | first model | may only raise the score for more transactions, larger amounts or a new device |
| PR AUC | 0.850 | 0.887 |
| Fraud found at 0.5% false positives | 87.5% | 92.3% |
| Card testing found | 86% | 100% |
| Low and slow found | 58% | 57% |

SIMULATED, from the [model report](model-report.md). The difference in PR AUC is +0.037, with a 95% interval from +0.027 to +0.049. The challenger is better on past data. It still starts in shadow: the holdout days say nothing about latency, alert volume or live data. The interval describes chance in the choice of cards, not the fact that the holdout contains only a few fraud waves.

## Canary and rollback

- 5% of the **cards**, chosen by a hash, for at least 3 days. If transactions were split instead, one customer would meet two models on one day.
- Stop conditions: alert share more than 20% away from the shadow period, more than 1% degraded scores, p99 above 8 ms.
- 5% of the cards at 24 M transactions per day are 1.2 M transactions and about 1,200 frauds per day (ESTIMATE, at 0.1% fraud). Enough for technical problems and alert volume, not for a detection rate without labels.
- Rollback: the old version stays loaded for 7 days. Target: 5 minutes.
