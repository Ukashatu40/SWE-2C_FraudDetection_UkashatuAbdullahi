# ADR-015: Bayesian aggregation, and stricter limits during a failure

Status: Accepted (Day 8), to be confirmed on Day 9 with the graph engine
Related: ADR-004 (risk-scoring asks the engines), brief pp.12, 25. Figures: [decision study](../09-risk-scoring/decision-study.md), SIMULATED

## Context

p.12 asks for three strategies. p.25 asks for a fallback when an engine fails. One of the strategies has to be the default, and the fallbacks need numbers.

## Decision

1. All three strategies are built and can be chosen per market, channel and card product. **Bayesian is the default.**
2. A missing engine makes the approval limit stricter. Its weight is shared out among the others.
3. The same happens when an engine answers with missing inputs.
4. A fallback can cause a step-up or a review, never a decline. Our own failure must not block a customer.
5. Rules with the actions BLOCK and STEP_UP_AUTH set a minimum, whatever the strategy says.

## Why Bayesian

| Strategy | Fraud not approved | Fraud declined | Genuine: step-up |
|---|---:|---:|---:|
| Weighted linear | 80.0% | 25.4% | 0.93% |
| Maximum | 83.1% | 47.3% | 1.62% |
| Bayesian | 83.1% | 64.8% | 1.05% |

Weighted linear has a design problem. With weights of 0.4, 0.3 and 0.3, a model that is certain (1000) gives only 300 points when the others are silent. One strong signal can never decline. Maximum solves that but ignores that two medium signals together are strong. Bayesian does both.

Its weakness is the assumption that engines are independent. They are not: rules and model see the same facts. Therefore the evidence of rules and graph counts only half (`trust`).

## Why the limits are 20

The first version used the usual limit of 100 when an input was missing. The study showed that the platform then became *more* lenient without feature-store: the model sees medians, finds nothing unusual, and approves. Two thirds of the fraud passed. The limits are now as strict as possible while at most about 2% of genuine customers get a step-up. Without feature-store that still stops only 37% of the fraud, so feature-store is the dependency to protect first.

## Consequences

- The default limit of 200 comes from the brief. The study suggests that a lower one would be better: at 50, 92% instead of 83% of fraud is stopped for 0.4 points more step-ups. This is a decision for the risk-director with real data.
- The evidence table for rules comes from few transactions above a score of 400. It must be measured again with real labels.
- The prior (1%) fits the synthetic data. Real card fraud is nearer to 0.1% (ASSUMED), and the prior must change with it.
