# Running platform

The decision path in code, built day by day next to the design. It uses the same files as the design: contracts from `api-specs/protobuf`, rules and windows from `configs`.

## Modules

| Module | Content | Depends on |
|---|---|---|
| contracts | classes generated from the .proto files | - |
| features-core | windows: definition, registry, in-memory store | contracts |
| rules-core | rule compiler, evaluator, rule set, lifecycle | features-core |
| rule-simulation | backtest with the production evaluator | rules-core |
| grpc-support | gRPC server lifecycle, health, metrics | - |
| ml-core | model features, ensemble, SHAP values, drift | features-core |
| ml-onnx | runs model packages with ONNX Runtime | ml-core |
| ml-evaluation | export of training data, decision study | ml-onnx, risk-core, rule-simulation |
| risk-core | strategies, limits, fallbacks, explanation | contracts |
| grpc-client | calls to other services: deadline, retry, circuit breaker | features-core |
| architecture-rules | dependency rules that every service is tested against | - |
| feature-store | service: windows and batch features in Redis | features-core, grpc-support |
| rule-engine | service: evaluates the rule set | rules-core, grpc-client, grpc-support |
| anomaly-detection | service: scores with the champion, challengers in shadow | ml-onnx, grpc-client, grpc-support |
| risk-scoring | service: asks the engines and decides | risk-core, grpc-client, grpc-support |

Structure inside a service ([ADR-012](../../docs/adr/ADR-012-ports-and-adapters.md)):

```
adapter/in/grpc  ->  application (use case, ports)  <-  adapter/out/redis, engines, metrics
                              |
                         core modules
```

## Run

Needs Java 25, Maven, Docker and the Python environment from the main README.

| Command | What it does |
|---|---|
| `mvn install` | builds and runs all tests; the Redis tests start a container |
| `./smoke.sh` | starts Redis and all services, checks them together, then stops one service after the other and checks the fallbacks |
| `./backtest.sh` | generates 31 days of synthetic data and writes [the report](../../docs/06-rules/backtest-report.md) |
| `./train.sh` | exports the training data, trains the models in a container, writes `models/` and [the report](../../docs/07-ml/model-report.md) |
| `./decision-study.sh` | replays 9 days with every strategy and every failure, writes [the study](../../docs/09-risk-scoring/decision-study.md) |
| `./benchmark.sh` | measures the evaluator; run it with nothing else running |

Settings come from environment variables: `GRPC_PORT`, `HTTP_PORT`, `CONFIG_DIR`, `REDIS_URI`, `REDIS_CLUSTER`, `MODEL_DIR`, `FEATURE_STORE_TARGET`, `RULE_ENGINE_TARGET`, `ANOMALY_DETECTION_TARGET`, `GRAPH_ANALYSIS_TARGET`. Deadlines, retries and the circuit breaker are in `configs/grpc/service-policies.yaml`.

## How to change it

| Change | Steps |
|---|---|
| New rule or threshold | edit `configs/rules/catalogue`, raise the version, name it in `rule-set.yaml`, add a case to `CatalogueTest`, run `backtest.sh` |
| New rule field | one line in `configs/rules/fields.yaml` and one resolver in `Fields.java`; a test fails if one is missing |
| New window | add it to `configs/features/windows.yaml`; no code |
| New model feature | add it to `configs/ml/features.yaml`; if it is not a window, also a resolver in `FeatureAssembler`; run `train.sh` and `decision-study.sh` |
| New model version | add a package to `configs/ml/training.yaml`, run `train.sh`, name it as challenger in `deployment.yaml` |
| Other weights, limits or fallbacks | edit `configs/risk-scoring/policy.yaml`, run `decision-study.sh` |
| Other inference engine | implement `ModelRunner` |
| Other database for the windows | implement `FeatureRepository` in a new adapter |
| New service | depend on grpc-support, follow the package structure, add the architecture test |

## Not built

- No service uses Kafka yet: no events with evaluations, scores or decisions, no repair consumer, no updates of reference data. Shadow rules and challengers run in the process instead of in a consumer.
- Rules come from files. PostgreSQL, the management API and the scheduled release of a new rule set to running pods are specified only.
- Batch features are read from Redis. The daily job that writes them is specified only.
- Decisions are not stored. risk-scoring gets its PostgreSQL table and outbox together with ingestion (Days 10 to 13).
- The graph engine is switched off in the scoring policy (Day 9).
- No TLS or authentication between the services. In the cluster this is the task of Istio (Day 10).
- Redis Cluster is supported by the client and the key design. It was tested for slot placement, not against a running cluster.
- customer-profile, reference-data, case-management, notification and analytics are specified, not planned as code.
