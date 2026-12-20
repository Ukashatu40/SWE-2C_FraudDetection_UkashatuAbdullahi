# ADR-014: Ensemble of models, and SHAP on the decision path

Status: Accepted (Day 8)
Related: ADR-013, brief pp.10-13, 33. Figures: [model report](../07-ml/model-report.md), SIMULATED

## Context

The brief asks to combine a supervised, an unsupervised and a sequence model, and to explain every score with the five most important features.

## Decision

1. **Supervised:** gradient boosted trees (LightGBM). **Unsupervised:** isolation forest, trained without labels.
2. **Combination:** stacking. A logistic regression on separate days learns the weights and makes the score a probability. A score of 800 means that about 8 of 10 such transactions are fraud.
3. **Novelty rule:** a transaction stranger than 99.75% of genuine ones gets a score of at least 250. That asks for a step-up and can never decline.
4. **Sequence model: designed, not built.** Interface and entry condition are below.
5. **Explanation:** exact SHAP values of the supervised model, calculated in Java during the request. The novelty rule appears as a feature of its own when it raised the score.

## Why stacking is not enough

Stacking gave the isolation forest a weight of almost zero, because it adds nothing to patterns that have labels. The forest is there for the others. To test that, the supervised model was trained again with one pattern hidden:

| Hidden pattern | Supervised finds | Isolation forest finds |
|---|---:|---:|
| Stolen card spree | 0% | 57% |
| Synthetic identity | 53% | 100% |
| Cloned card abroad | 74% | 100% |
| Card testing | 0% | 4% |
| Low and slow | 0% | 1% |

The novelty rule keeps this benefit. Its price is a step-up for about 0.2% of genuine transactions. It does not help against card testing or low and slow fraud.

## Alternatives considered

| Option | Why not |
|---|---|
| Weighted average | scores are no longer probabilities; weaker in the report |
| Maximum of the models | passes every false alarm of the forest on; weakest in the report |
| Logistic regression alone | easy to explain, and better than the first tree model at 0.1% false positives. It falls behind from 0.5% on. It stays as baseline in every report |
| LIME | random samples give different explanations for the same decision, which is hard to defend before a regulator |
| SHAP after the decision, in a consumer | saves 0.6 ms, but the decision record would be incomplete when it is written |

## Sequence model

It would read the last 20 transactions of a card and look for an unusual order. Interface: one more ONNX file in the package and one more input of the stack. feature-store already keeps those transactions (stream `card_all`), and `GetFeatures` would return them.

It is not built for two reasons. The synthetic history was made without order patterns, so any result would say nothing. And the velocity windows already describe most of the recent history. It is built when labels exist and it finds at least 5 points more low and slow fraud in shadow than the champion. Today's model finds 58% of that pattern at 0.5% false positives.

## Consequences

- SHAP explains why the model gave a score. It does not prove that a feature caused fraud.
- SHAP takes most of the inference time: about 0.6 ms of 0.9 ms. Fewer or smaller trees are the way to reduce it.
- A new label distribution changes the calibration. It is checked with every label cohort ([monitoring.md](../07-ml/monitoring.md)).
