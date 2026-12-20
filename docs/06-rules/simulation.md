# Rule simulation

Source: pp.9, 32. Report of the last run: [backtest-report.md](backtest-report.md). Settings: [simulation.yaml](../../configs/rules/simulation.yaml).

## Method

1. Read the labelled history in the order in which it was received.
2. Rebuild every window from the transactions themselves. Nothing that came later can influence a result.
3. Evaluate with the same compiled rules and the same evaluator as production.
4. Count, after one day of warm-up that fills the 24 hour windows.

Simulation and production share the code, so a backtest cannot pass because of a second, friendlier implementation. The Redis script is a second implementation of the windows; a test compares both on random traffic with repeated and late transactions.

## Report

| Field [PDF p.32] | Definition |
|---|---|
| Transactions evaluated | after warm-up |
| Transactions flagged | at least one active rule triggered |
| Confirmed fraud, confirmed legitimate in the flagged set | by label |
| Detection rate | flagged fraud / all fraud |
| False positive rate | flagged genuine / all genuine |
| Estimated annual fraud prevented | (blocked fraud + stepped-up fraud x 0.9) x 365 / 30. The 0.9 is ASSUMED |
| Estimated annual customer friction | genuine transactions blocked or challenged x 365 / 30 |

Additions [ENH]: results per fraud pattern, fraud that only one rule found, and rules that never triggered.

## Where history comes from

| Topic | Decision |
|---|---|
| Source | an archive of enriched transactions in object storage, owned by rule-engine and written by its consumer group rule-engine.history-archiver. Kafka keeps the topic for 7 days only |
| Why not the analytics database | it keeps aggregates and events, not the full enriched transaction that rules read |
| Retention | 120 days (ASSUMED): 30 days of window plus 90 days until labels are mature |
| Size | ESTIMATE: 24M transactions a day x 3 KB = 72 GB a day, about 2.9 TB for 120 days at a compression of 3 (ASSUMED) |
| Personal data | only the pseudonyms the topic already carries |
| Labels | case resolutions and chargeback outcomes, through rule-engine.label-reader |

## Two windows instead of one

The brief asks for 30 days of history and also says that labels take 30 to 90 days (pp.15, 17). The latest 30 days therefore cannot give a reliable detection rate. A simulation uses two periods:

| Period | Answers |
|---|---|
| Latest 30 days | How many alerts, how much friction with today's traffic? |
| 30 days that ended 90 days ago | How much fraud found, how precise? |

The sample has complete labels and uses one period.

## Limits

- A backtest only contains fraud that somebody noticed.
- Declined transactions have no outcome. The old rules hide what a new rule would have found there.
- Customers and attackers would have reacted to the new rule. Shadow mode has the same limit.
- The history is synthetic. The generator was written after the rules, and the rules were not tuned to it afterwards.

Run it with `samples/platform/backtest.sh`. A check fails when rules change and the report is not updated.
