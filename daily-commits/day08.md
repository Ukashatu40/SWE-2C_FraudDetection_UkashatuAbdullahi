# Day 8: ML Model Serving and Anomaly Detection Architecture

Commit tag: Day08_ML_Architecture
Date: 2026-12-20
Hours worked: [fill]

## Work done

- 40 model features in the six categories of the brief, calculated by the same code in training and production
- Training pipeline in a container: boosted trees, isolation forest, calibration, two registered versions, generated report
- anomaly-detection: ONNX Runtime in the process, SHAP values, canary, challengers in shadow, drift monitor
- risk-scoring: engines asked in parallel, three strategies, profiles, fallbacks, explanation
- Shared client with deadline, retry and circuit breaker from the service policies
- Decision study: every strategy and every failure on 9 days of synthetic data
- Registry, pipeline, feature store, monitoring, champion and challenger, fallback matrix for 12 services, Netflix case
- ADR-013, ADR-014, ADR-015
- Contract change: centrality rank in the decision

## Decisions

- ONNX Runtime inside the Java service
- Stacking, plus a minimum score for very unusual transactions, because stacking ignores the model without labels
- Bayesian aggregation as default
- Missing inputs make approval stricter
- Drift is checked every hour over the last 24 hours
- Redis never evicts: a lost counter must be noticed
- The sequence model is designed, not built

## Results

- 119 tests and all 19 design checks pass
- ComputeScore with two engines p50 4.2 to 4.3 ms, p99 10.1 to 10.8 ms over 2 runs (MEASURED, one laptop, one caller)
- 83% of fraud not approved, 1.05% of genuine payments with a step-up (SIMULATED)

## Problems

- The converted isolation forest took 2.7 ms per transaction. Written as one tree ensemble it takes 0.02 ms
- With feature-store down the first version approved two thirds of the fraud. Limits are now stricter, and it is still the weakest point (37% stopped)
- Checking drift per hour gave a false alert in 160 of 216 hours
- ONNX Runtime has no library for Intel Macs after 1.23.2

## Open

- Scores and decisions are not published or stored yet
- No measurement with many callers
- Prior and evidence tables must be measured again with real data

## Next

- Day 9: graph analysis
