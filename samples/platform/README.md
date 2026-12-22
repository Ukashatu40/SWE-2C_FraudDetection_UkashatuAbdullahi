# Running platform

The decision path in code, built day by day next to the design. It uses the same files as the design: contracts from `api-specs/protobuf`, rules and windows from `configs`.

## Modules

| Module | Content | Depends on |
|---|---|---|
| contracts | classes generated from the .proto files | - |
| features-core | windows: definition, registry, in-memory store | contracts |
| rules-core | rule compiler, evaluator, rule set, lifecycle | features-core |
| rule-simulation | backtest with the production evaluator | rules-core |
| observability | log standard (JSON formatter with masks), span attributes, trace context for the outbox; copies the pinned OpenTelemetry agent to `target/otel` ([logging](../../docs/12-observability/logging.md), [tracing](../../docs/12-observability/tracing.md)) | - |
| grpc-support | gRPC server lifecycle, health, metrics | observability |
| ml-core | model features, ensemble, SHAP values, drift | features-core |
| ml-onnx | runs model packages with ONNX Runtime | ml-core |
| ml-evaluation | export of training data, graph study, graph latency, decision study | ml-onnx, graph-neo4j, risk-core, rule-simulation |
| graph-core | graph facts, score, community rules, interfaces to the graph | contracts |
| graph-neo4j | the graph in Neo4j; runs the Cypher files of configs/graph | graph-core |
| risk-core | strategies, limits, fallbacks, explanation | contracts |
| grpc-client | calls to other services: deadline, retry, circuit breaker; a fallback is logged at most every 10 s | features-core, observability |
| card-core | card number to keyed hash, key versions, one name per card | - |
| architecture-rules | dependency rules that every service is tested against | - |
| feature-store | service: windows and batch features in Redis | features-core, grpc-support |
| rule-engine | service: evaluates the rule set | rules-core, grpc-client, grpc-support |
| anomaly-detection | service: scores with the champion, challengers in shadow | ml-onnx, grpc-client, grpc-support |
| graph-analysis | service: graph lookups, Kafka consumers, nightly jobs | graph-neo4j, grpc-support |
| risk-scoring | service: asks the engines and decides | risk-core, grpc-client, grpc-support |
| gateway-guard | decides about every request at the edge, next to Envoy: scopes, limits, schema, API keys, 5 s cache | grpc-support |
| detection-probe | operations tool: replays known attacks against risk-scoring every 5 minutes, for the alert on the detection rate ([ADR-024](../../docs/adr/ADR-024-detection-rate-alert.md)) | grpc-support |
| transaction-ingestion | service: accepts a payment, protects card and personal data, stores it, looks up, asks for the decision, publishes | card-core, grpc-client, grpc-support |

Structure inside a service ([ADR-012](../../docs/adr/ADR-012-ports-and-adapters.md)):

```
adapter/in/grpc, kafka, schedule  ->  application (use case, ports)  <-  adapter/out/redis, engines, metrics
                              |
                         core modules
```

## Run

Needs Java 25, Maven, Docker and the Python environment from the main README.

| Command | What it does |
|---|---|
| `mvn install` | builds and runs all tests; the tests of Redis, Neo4j, Kafka and PostgreSQL start containers |
| `./smoke.sh` | starts Redis, Kafka, Neo4j, PostgreSQL and all services, sends payments through the public contract and through the gateway, then stops one service after the other and checks the fallbacks. Every service runs with the OpenTelemetry agent, next to a Collector and Jaeger: one trace from the gateway to Kafka, the trace id in logs and events, what the sampler keeps (`--no-tracing` without) |
| `./backtest.sh` | generates 31 days of synthetic data and writes [the report](../../docs/06-rules/backtest-report.md) |
| `./train.sh` | exports the training data, trains the models in a container, writes `models/` and [the report](../../docs/07-ml/model-report.md) |
| `./graph-study.sh` | replays the month through Neo4j, writes [the study](../../docs/08-graph/graph-study.md) and the graph answers for the decision study; about 15 minutes |
| `./graph-latency.sh` | measures lookups and updates on 1 million cards, writes [the figures](../../docs/08-graph/graph-latency.md), about 25 minutes; run it with nothing else running |
| `./decision-study.sh` | replays 9 days with every strategy and every failure, writes [the study](../../docs/09-risk-scoring/decision-study.md) |
| `./benchmark.sh` | measures the evaluator; run it with nothing else running |
| `python samples/delivery/image_test.py --build` (repository root) | builds the image of every service from its Dockerfile, checks size, user, labels and ports, starts it read-only with its real stores, calls its gRPC method, scans it and writes [the results](../../docs/11-infrastructure/images.md); builds and scans eight images, so it takes long |
| `python samples/delivery/cluster_test.py` (repository root, after the images) | runs feature-store, rule-engine and risk-scoring from the generated Kubernetes files in k3s with Argo Rollouts, under load: a rolling update, a blue-green release and three chaos experiments ([deployment](../../docs/11-infrastructure/deployment.md)) |

Settings come from environment variables: `GRPC_PORT`, `HTTP_PORT`, `CONFIG_DIR`, `REDIS_URI`, `REDIS_CLUSTER`, `MODEL_DIR`, `FEATURE_STORE_TARGET`, `RULE_ENGINE_TARGET`, `ANOMALY_DETECTION_TARGET`, `GRAPH_ANALYSIS_TARGET`, `NEO4J_URI`, `NEO4J_ANALYTICS_URI`, `NEO4J_USER`, `NEO4J_PASSWORD`, `KAFKA_SERVERS`, `ARCHIVE_DIR`, `RISK_SCORING_TARGET`, `CUSTOMER_PROFILE_TARGET`, `POSTGRES_URI`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `KEY_DIR`, `CELL`, `SERVICE_VERSION` and `SERVICE_ENVIRONMENT` (for the log lines), and the `OTEL_*` settings of the agent ([tracing.md](../../docs/12-observability/tracing.md)). Deadlines, retries and the circuit breaker are in `configs/grpc/service-policies.yaml`.

## How to change it

| Change | Steps |
|---|---|
| New rule or threshold | edit `configs/rules/catalogue`, raise the version, name it in `rule-set.yaml`, add a case to `CatalogueTest`, run `backtest.sh` |
| New rule field | one line in `configs/rules/fields.yaml` and one resolver in `Fields.java`; a test fails if one is missing |
| New window | add it to `configs/features/windows.yaml`; no code |
| New model feature | add it to `configs/ml/features.yaml`; if it is not a window, also a resolver in `FeatureAssembler`; run `train.sh` and `decision-study.sh` |
| New model version | add a package to `configs/ml/training.yaml`, run `train.sh`, name it as challenger in `deployment.yaml` |
| New fraud template | add a Cypher file to `configs/graph/templates` and an entry to `configs/graph/policy.yaml`, add a case to `Neo4jGraphTest` and to `samples/graph/sample_queries.py`, run `graph-study.sh` and `decision-study.sh` |
| Other graph limits or strengths | edit `configs/graph/policy.yaml`, run the same two scripts |
| Other graph database | implement the three interfaces of graph-core |
| Other weights, limits or fallbacks | edit `configs/risk-scoring/policy.yaml`, run `decision-study.sh` |
| Other inference engine | implement `ModelRunner` |
| New market | add it to a cell in `configs/security/data-protection.yaml`; no code |
| New route, client or limit at the gateway | edit `configs/gateway`, run `samples/gateway/generate_gateway.py` and `samples/api-contracts/build_openapi.py`, then `samples/gateway/gateway_test.py` |
| New call between services | add the caller in `configs/grpc/service-policies.yaml`, run `samples/security/generate_security.py`; without it the mesh refuses the call |
| New table or column of ingestion | add a migration `V2__...sql`; never change an old one. Removing or renaming takes two releases (expand, then contract): a destructive statement is allowed only in a file named `__contract_`, which `check_delivery.py` enforces |
| Other database for the windows | implement `FeatureRepository` in a new adapter |
| New service | depend on grpc-support, follow the package structure, add the architecture test; add it to `configs/delivery/services.yaml` and run `samples/delivery/generate_delivery.py` for its Dockerfile and Kubernetes files |
| Other pods, limits, autoscaling or release way | edit `configs/delivery/services.yaml`, run `samples/delivery/generate_delivery.py` and `check_delivery.py` |
| New dependency | run `image_test.py`: the image must stay below 100 MB compressed; a large generated jar can be cut with `shrink_jars` ([ADR-027](../../docs/adr/ADR-027-images.md)) |

## Not built

- The web application firewall at the edge, and the way of security events from the gateway into the audit trail. An identity provider is not part of the platform; the tests use a stand-in.
- transaction-ingestion writes the raw and the enriched events, and graph-analysis reads them. Missing: events with evaluations, scores, graph signals or decisions, no repair consumer, no updates of reference data. Shadow rules and challengers run in the process instead of in a consumer.
- Rules come from files. PostgreSQL, the management API and the scheduled release of a new rule set to running pods are specified only.
- Batch features are read from Redis. The daily job that writes them is specified only.
- transaction-ingestion stores the action and the score. The full decision with its reasons is not stored yet: risk-scoring gets its PostgreSQL table and outbox together with the audit service, which is specified and not built.
- transaction-ingestion asks customer-profile, which does not exist, and has no device-risk provider, no location database and no exchange rates. Every payment is therefore marked degraded, and the approval limit is stricter ([what that costs](../../docs/09-risk-scoring/decision-study.md)).
- The deletion of old payments and card links is specified only.
- The graph has no replica (Enterprise Edition), its archive is a directory, and the daily comparison with the ledger waits for a read API of the ledger.
- No TLS between the services here. In the cluster it comes from Istio. transaction-ingestion trusts the headers that the sidecar writes, so without the mesh anyone who can reach its port can claim to be any client.
- Redis Cluster is supported by the client and the key design. It was tested for slot placement, not against a running cluster.
- customer-profile, reference-data, case-management, notification and analytics are specified, not planned as code.
- The cluster runs only in a local k3s: no cloud account, no second region, no Argo CD, External Secrets, Kyverno or OpenTelemetry operator. Failover and the cloud-side chaos experiments are specified, not run ([DR plan](../../docs/13-dr/dr-plan.md)).
