# Model monitoring

Source: pp.11, 15, 33. Specification: [monitoring.yaml](../../configs/ml/monitoring.yaml) with all metrics, alerts and triggers. Diagram: [monitoring and retraining](../../diagrams/ml/pipeline.md).

## Drift of the inputs: PSI

`PSI = sum over bins of (actual - expected) * ln(actual / expected)`

- Ten bins per feature from the training data, plus one for "no value".
- Checked every hour, alert above 0.25 [PDF]. Above 0.10 it is shown, without an alert.
- Each pod counts in memory and stores no transaction. Every pod sees a random part of the traffic, so the median pod is used.

**One hour alone is the wrong period.** The decision study checked 9 days that contain no drift:

| Comparison with the training data | Checks | False alerts |
|---|---:|---:|
| Each hour by itself | 216 | 160 |
| The last 24 hours, every hour | 192 | 0 |

At night people behave differently from the average day, and PSI reports that as drift. So the check runs every hour, as the brief asks, but over the last 24 hours. The hour of the day and the weekend flag are not watched, because the calendar does not drift. Real changes are found: doubled amounts and a loss of all card-present traffic both gave an alert (SIMULATED).

The price: a sudden change needs some hours until it is visible. Sudden failures have their own alerts (`ModelInputsMissing`, trigger rate of rules).

## Drift of the scores: Kolmogorov-Smirnov

The largest distance between two cumulative distributions, alert above 0.10 (ASSUMED). In the 9 quiet days it stayed below 0.05; doubled amounts gave 0.17.

The p-value of the test is not used. With millions of transactions per day even a difference of 0.001 is "significant". The distance says how large a change is.

Scores are compared before the novelty rule, because its minimum of 250 would hide a shift.

## Performance, although labels are late

Chargebacks arrive after 30 to 90 days. There are three answers at different times:

| When | What | What it can show | What it cannot show |
|---|---|---|---|
| Hours | decisions of analysts, failed step-ups, calls from customers | precision of alerts | missed fraud |
| 30 and 60 days | chargebacks so far | detection rate, provisional | the final rate |
| 90 days | complete labels | final report, training data | - |

- Every figure is calculated per week of transactions and shows the age of its labels. A week is never compared with a week of another age.
- The weekly detection rate (trigger below 90%) uses the newest week whose labels are at least 30 days old. **It therefore reports a problem at the earliest after 30 days.** Drift and case precision have to cover that time.
- **Declined transactions have no chargeback.** Labels exist only for what was approved, so a model that trains on them forgets the fraud it blocks. Analysts therefore check a random sample of declined transactions, and the step-up result counts as a label.

## Retraining

| Trigger | Starts |
|---|---|
| PSI above 0.25 | a check of the source first, then training |
| Weekly detection rate below 90% | training, and new rules for the missed pattern |
| 90 days since the last training | training |

A trigger starts the pipeline. It never deploys. If a channel sends a wrong field, PSI rises as well, and a model trained on that data would learn the mistake. This is why the source is checked first.

On the synthetic data 83% of fraud is not approved, so the 90% trigger would fire at once. Of the 108 missed cases, 51 are card testing and 45 are "low and slow" fraud.

## Reports

Weekly and after each label cohort, from read model RM-MODEL-PERFORMANCE: figures per version, role, market, channel and fraud pattern, calibration per score band, and the list of drifted features.
