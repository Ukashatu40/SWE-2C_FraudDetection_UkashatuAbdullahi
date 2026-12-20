# Model serving

Source: pp.10-11, 33. Decisions: [ADR-013](../adr/ADR-013-inference-engine.md), [ADR-014](../adr/ADR-014-ensemble-and-explanation.md). Diagram: [serving](../../diagrams/ml/serving.md). Code: [samples/platform](../../samples/platform/README.md), modules ml-core, ml-onnx, anomaly-detection.

## One request

1. Read the windows and batch features from feature-store (deadline 10 ms).
2. Build the model input, 40 values. A value that does not exist stays empty. A value that could not be read becomes the population median and is named in `missing_features`.
3. Choose the model for this card: champion or canary.
4. Run both models, combine them, apply the novelty rule.
5. Calculate SHAP values and answer.
6. After the answer: score with the challengers, count the input for the drift monitor.

"No value" and "not readable" are different on purpose. A new card has no previous transaction, and the model has learned what that means. A failed read must not look like a new card.

## Families that were considered (p.10)

| Family | Decision |
|---|---|
| Logistic regression | baseline in every report; easy to explain |
| Gradient boosted trees | **champion**: strong on tables, fast, exact SHAP values |
| Random forest | close to boosted trees, larger and slower |
| LSTM, Transformer | designed as sequence model, not built (ADR-014) |
| Isolation forest | **used** for patterns without labels: fast, needs no scaling |
| Autoencoder, one-class SVM, DBSCAN | autoencoder: harder to explain and to calibrate. The other two become slow with many rows |

## Latency

| Part | p50 | p99 | Basis |
|---|---:|---:|---|
| Limit for inference | | 10 ms | [PDF] p.10 |
| Own computation in the latency budget | | 8 ms | TARGET |
| Models, ensemble and SHAP | 0.88 ms | 1.6 to 2.2 ms | MEASURED |
| Score, with feature-store and network | 3.2 ms | 7.0 to 13.9 ms | MEASURED |
| ComputeScore, with both engines | 4.2 to 4.3 ms | 10.1 to 10.8 ms | MEASURED |
| ComputeScore, also with the graph (Day 9, 4 runs) | 5.1 to 8.8 ms | 13.5 to 69 ms | MEASURED |

MEASURED: two runs of `smoke.sh` on 2026-12-20, one laptop (Intel i9-9880H), all processes on the same machine, one caller, 5,000 calls per figure. There is no real network and no load in it, so it shows that the computation fits the budget and not that production will meet it. 0.2 to 0.4% of the decisions were degraded because a deadline was missed.

With the graph (Day 9) the four runs had 15, 1,917, 23 and 55 degraded decisions of 5,000. The second run is the one with a p99 of 69 ms. It did not happen again, and its cause is not known. Other programs were using the laptop, but that is not proven to be the reason. The smoke test now names the missing engine and fails above 2%.

## Other requirements of p.11

| Requirement | How |
|---|---|
| Warm-up | 5,000 runs per model before the gRPC port opens. They use the examples from training and compare the answers |
| A/B split | the canary share in [deployment.yaml](../../configs/ml/deployment.yaml); a hash of the card decides, so a card keeps its model on every pod |
| Feature store | one call that records and reads ([feature-store.md](feature-store.md)) |
| Drift | [monitoring.md](monitoring.md) |
| Ensemble | stacking, weighted average and maximum are built; stacking is used |

## Scaling

The service has no state except the drift counters, so it scales by adding pods. ONNX Runtime uses one thread per request: the job is too small to share. At the design peak of 3,000 transactions per second, 0.9 ms of computation each needs about 2.7 cores for the champion, and about 4 with one challenger (ESTIMATE, from the p50 above, at 100% utilisation). With a challenger, 6 pods with 2 cores in two zones are 33% busy, and 67% busy after the loss of one zone.

Shadow work runs on one thread with a queue of 1,000. When the queue is full it is dropped and counted. A decision never waits for a challenger.

## Not built

- Scores are not published to fraud.ml.scores, because the services have no Kafka connection yet. Challenger scores are visible as metrics only.
- Models are read from a directory instead of object storage.
- A new version needs a restart.
