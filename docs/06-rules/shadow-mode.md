# Shadow mode and A/B comparison

Source: pp.9, 32. An approved rule runs on live traffic for at least 7 days without influence on any decision.

## Design

| Topic | Decision |
|---|---|
| Where it runs | a consumer of fraud.transactions.enriched (group rule-engine.shadow-evaluator, policy PO-SHADOW), in its own deployment. It cannot slow a decision, and it can catch up after a stop |
| Same inputs | features are read for the receive time of the transaction, so a delay in the consumer does not change the windows |
| Same code | the production evaluator; results carry `shadow = true` |
| Comparison | on the same transactions, matched by transaction_id. This is a paired comparison and needs no split of customers into groups |

**Difference in the sample.** samples/platform has no Kafka yet. There the shadow rules run in the same process after the response was sent, on one thread with a queue of 1,000. When the queue is full, shadow work is dropped and counted.

## After 7 days

Limits are in [lifecycle.yaml](../../configs/rules/lifecycle.yaml), all ASSUMED:

| Criterion | Limit |
|---|---|
| Additional alerts compared with the active set | at most 10% |
| False positive rate of the rule itself | at most 0.5% |
| p99 of its evaluation | at most 0.5 ms |

Seven days are enough for alert volume, friction and latency. They are **not** enough for the false positive rate, because most labels arrive later (p.15). At day 7 that figure uses analyst case resolutions only and is marked as provisional. It is calculated again at 30 and 90 days, and the rule returns to review if it fails then.

Seven days also cover each weekday only once. A rule about salaries or holidays needs a longer period, which the reviewer can demand.

## When A/B groups are needed

Shadow mode cannot show how customers react to a step-up. Where this matters, a rule is activated for a fixed share of cards, chosen by a keyed hash of the card, and compared with the rest. This is an option for step-up rules and not the default.
