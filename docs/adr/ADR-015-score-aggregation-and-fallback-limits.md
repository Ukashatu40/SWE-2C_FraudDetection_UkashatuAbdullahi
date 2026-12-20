# ADR-015: Bayesian aggregation, and stricter limits during a failure

Status: Accepted (Day 8), confirmed on Day 9 with the graph engine
Related: ADR-004 (risk-scoring asks the engines), brief pp.12, 25. Figures: [decision study](../09-risk-scoring/decision-study.md), SIMULATED

## Context

p.12 asks for three strategies. p.25 asks for a fallback when an engine fails. One of the strategies has to be the default, and the fallbacks need numbers.

## Decision

1. All three strategies are built and can be chosen per market, channel and card product. **Bayesian is the default.**
2. A missing engine makes the approval limit stricter. Its weight is shared out among the others.
3. The same happens when an engine answers with missing inputs.
4. A fallback can cause a step-up or a review, never a decline. Our own failure must not block a customer.
5. If neither rules nor model answer, the customer gets at least a step-up, even if the graph answers. Most fraud has no link in the graph, so a graph that finds nothing is no reason to approve. (Added on Day 9, when a test showed that such a payment was approved.)
6. Rules with the actions BLOCK and STEP_UP_AUTH set a minimum, whatever the strategy says.
7. A graph score from 800, one step from a confirmed fraudster, sets a minimum of a step-up. (Added on Day 10. The smoke test showed that a model that was very sure, score 1 of 1000, brought the total down to 29. With all engines complete that is an approval on the device of a known fraudster. The model does not see this link, so its certainty is no counter-argument.)

## Why Bayesian

| Strategy | Fraud not approved | Fraud declined | Genuine: step-up |
|---|---:|---:|---:|
| Weighted linear | 85.3% | 18.2% | 0.83% |
| Maximum | 88.4% | 54.9% | 1.63% |
| Bayesian | 88.4% | 67.1% | 1.05% |

Both stop the same share of fraud, but maximum asks 0.6 points more genuine customers and leaves more work to analysts, because it declines less.

Weighted linear has a design problem. With weights of 0.4, 0.3 and 0.3, a model that is certain (1000) gives only 300 points when the others are silent. One strong signal can never decline. Maximum solves that but ignores that two medium signals together are strong. Bayesian does both.

Its weakness is the assumption that engines are independent. They are not: rules and model see the same facts. Therefore the evidence of rules and graph counts only half (`trust`).

## Why the limits are 20

The first version used the usual limit of 100 when an input was missing. The study showed that the platform then became *more* lenient without feature-store: the model sees medians, finds nothing unusual, and approves. Two thirds of the fraud passed. The limits are now as strict as possible while at most about 2% of genuine customers get a step-up. Without feature-store that still stops only 47% of the fraud, so feature-store is the dependency to protect first.

## Consequences

- The minimum of point 7 raised the stopped fraud from 84.5% to 88.4% and cost no additional genuine step-up (SIMULATED). The fraud links in the data are invented. In reality, family members share devices, so some genuine customers will be asked. They are never declined for it.
- The default limit of 200 comes from the brief. The study suggests that a lower one would be better: at 50, 96% instead of 88% of fraud is stopped for 0.4 points more step-ups. This is a decision for the risk-director with real data.
- The evidence table for rules comes from few transactions above a score of 400. It must be measured again with real labels.
- The prior (1%) fits the synthetic data. Real card fraud is nearer to 0.1% (ASSUMED), and the prior must change with it.
