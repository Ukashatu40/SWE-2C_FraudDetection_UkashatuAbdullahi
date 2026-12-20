# ADR-013: ONNX Runtime inside the Java service

Status: Accepted (Day 8)
Related: ADR-001 (language), ADR-012 (ports and adapters), brief pp.10, 33

## Context

Inference must take less than 10 ms (p.10). anomaly-detection has 25 ms for everything, including the read from feature-store. Models are trained in Python. The brief names ONNX Runtime, TensorFlow Serving and a FastAPI server.

## Decision

1. Models are exported to ONNX and run with ONNX Runtime inside the Java process.
2. The engine sits behind one interface with one method (`ModelRunner`). ml-core does not know ONNX.
3. The features are calculated by the same Java class in training and in production. The training data is exported with it.
4. A package carries 100 examples with the answers from training. The service compares them at the start and refuses a model that answers differently.

## Alternatives considered

| Option | For | Against |
|---|---|---|
| ONNX Runtime in the Java service (chosen) | no network hop; one process to scale and watch; works for trees, forests and neural networks | a new model version needs a rolling restart; native library in the image |
| FastAPI server in Python | simplest for the ML team; SHAP library available | one more hop and one more service on the decision path; features would be calculated twice, in two languages |
| TensorFlow Serving | mature, batching, versions without restart | made for TensorFlow; our main model is a tree ensemble |
| Tree code in plain Java only | fastest for this one model | every new model type would need its own code |

## Consequences

- A release of a model is a release of configuration, with a rolling restart of one service. Challengers are loaded next to the champion, so a promotion or a rollback between loaded versions changes one line.
- The converter matters. The standard converter turned the isolation forest into 2,711 nodes, which took 2.7 ms (p50). Written as one tree ensemble it takes 0.02 ms with the same result (MEASURED, laptop).
- ONNX Runtime has no library for Intel Macs after 1.23.2. A Maven profile uses that version there, and the current one everywhere else. The parity test covers both.

## Validation

ModelPackageTest: 100 examples per package, probability within 1e-4, SHAP values within 1e-5 of LightGBM. Latency is in [serving.md](../07-ml/serving.md).
