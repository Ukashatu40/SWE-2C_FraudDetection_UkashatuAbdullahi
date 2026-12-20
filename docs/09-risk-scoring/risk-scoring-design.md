# Risk scoring and explanation

Source: pp.12-13, 25. Decisions: [ADR-004](../adr/ADR-004-critical-path-orchestration.md), [ADR-015](../adr/ADR-015-score-aggregation-and-fallback-limits.md). Configuration: [policy.yaml](../../configs/risk-scoring/policy.yaml). Diagram: [decision](../../diagrams/ml/decision.md). Code: modules risk-core and risk-scoring.

## Steps

1. Ask all engines at the same time, each with its own deadline.
2. Combine the scores that arrived.
3. Apply the fallback of each missing engine.
4. Apply the minimum that a blocking rule, a step-up rule or a strong graph signal demands.
5. Compare with the limits of the profile.
6. Build the explanation.

Steps 2 to 6 are plain Java without network or clock. The same input gives the same decision, so any past decision can be calculated again.

## Strategies, with one example

Rules 520, ML 640, graph 760, default weights 0.4, 0.3 and 0.3:

| Strategy | Calculation | Score | Action |
|---|---|---:|---|
| Weighted linear | 0.4 x 520 + 0.3 x 640 + 0.3 x 760 | 628 | manual review |
| Maximum | max(520, 640, 760) | 760 | manual review |
| Bayesian | see below | 999 | decline |

Bayesian, in log-odds, where logit(p) = ln(p / (1 - p)) and the prior is 1%, logit -4.595:

| Engine | Score means fraud in | logit | Step from the prior | Trust | Counts |
|---|---:|---:|---:|---:|---:|
| Rules 520 | 92.3% | 2.489 | 7.084 | 0.5 | 3.542 |
| ML 640 | 64.0% | 0.575 | 5.170 | 1.0 | 5.170 |
| Graph 760 | 78.0% | 1.266 | 5.861 | 0.5 | 2.930 |

-4.595 + 3.542 + 5.170 + 2.930 = 7.047, which is a probability of 99.9%. Three independent warnings are far stronger than one. Weighted linear averages them and sees a medium risk.

Weights depend on market and channel, for example more weight on the graph for UPI in India, where mule accounts matter most.

## Limits

| Profile | Approve below | Review from | Decline from | Reason |
|---|---:|---:|---:|---|
| DEFAULT-v1 | 200 | 600 | 800 | p.12 |
| ATM-v1 | 200 | 500 | 700 | cash cannot be recalled |
| IN-UPI-v1 | 150 | 600 | 800 | transfers are final within seconds |
| CORPORATE-v1 | 250 | 650 | 850 | travel and large amounts are normal |

The profile with the most matching keys wins. All except the default are ASSUMED. A policy with a gap, limits in the wrong order or weights that do not add up to 1 stops the start of the service.

## Explanation

| Asked on p.13 | Field of RiskDecision |
|---|---|
| Triggered rules with matched values | `triggered_rules` |
| Top 5 features | `top_features`, SHAP values in log-odds |
| Path to known fraud | `hops_to_known_fraud`, `graph_relationships` |
| Known fraud patterns in the graph | `topology_matches` (added on Day 9) |
| Community suspicion, centrality rank | `community_suspicion_score`, `graph_centrality_rank` (added today) |
| Weight of each engine | `contributions` with score, weight and points |
| Readable text | `explanation_text` |

Example from the running services:

> Score 1000 of 1000, declined under profile DEFAULT-v1. Bayesian: rules 770 (weight 0.50, 294 points), ML 991 (weight 1.00, 706 points). Triggered rules: AMT-003 Amount far above the cardholder's average; DEV-001 New device with an unusual amount; DEV-002 Suspicious new device hiding its identity. A rule demands a step-up. Raised the ML score most: device_match_score, amount_sum_1h, amount_ratio_90d, amount_zscore_90d, ecom_share_90d.

The text names rules and features, never a person, card or amount. Versions of model, rule set and profile are stored with it.

## What the study shows

The [decision study](decision-study.md) replays 9 days through the production code (SIMULATED):

- 88.4% of the fraud is not approved, 99.5% by amount. Of the 74 approved cases, 51 are card testing with tiny amounts, 11 are low and slow fraud and 12 belong to stolen cards.
- The graph adds 5.3 points at the same limits. Almost all of it is low and slow fraud: 37 instead of 22 of 85 cases are declined, and 11 instead of 41 are approved. Until Day 10 it added only 1.4 points, because a sure model could outvote it (ADR-015, point 7).
- 1.05% of genuine payments get a step-up, 0.012% are declined.
- Losing feature-store costs far more detection than losing any engine.

## Not built

- Decisions are not stored in PostgreSQL and not published to Kafka. `GetRiskScore` therefore has no data source yet (Days 10 to 13).
- The evidence table of the graph rests on 50 invented fraud cases ([graph study](../08-graph/graph-study.md)). It has to be measured again with real data.
- Changes to the policy need a restart.
