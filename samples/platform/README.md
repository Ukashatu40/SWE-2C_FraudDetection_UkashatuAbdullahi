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
| architecture-rules | dependency rules that every service is tested against | - |
| feature-store | service: windows and batch features in Redis | features-core, grpc-support |
| rule-engine | service: evaluates the rule set | rules-core, grpc-support |

Structure inside a service ([ADR-012](../../docs/adr/ADR-012-ports-and-adapters.md)):

```
adapter/in/grpc  ->  application (use case, ports)  <-  adapter/out/redis, featurestore, metrics
                              |
                         core modules
```

## Run

Needs Java 25, Maven, Docker and the Python environment from the main README.

| Command | What it does |
|---|---|
| `mvn install` | builds and runs all tests; the Redis tests start a container |
| `./smoke.sh` | starts Redis and both services, checks them together, then stops feature-store and checks again |
| `./backtest.sh` | generates 31 days of synthetic data and writes [the report](../../docs/06-rules/backtest-report.md) |
| `./benchmark.sh` | measures the evaluator; run it with nothing else running |

Settings come from environment variables: `GRPC_PORT`, `HTTP_PORT`, `CONFIG_DIR`, `REDIS_URI`, `REDIS_CLUSTER`, `FEATURE_STORE_TARGET`.

## How to change it

| Change | Steps |
|---|---|
| New rule or threshold | edit `configs/rules/catalogue`, raise the version, name it in `rule-set.yaml`, add a case to `CatalogueTest`, run `backtest.sh` |
| New rule field | one line in `configs/rules/fields.yaml` and one resolver in `Fields.java`; a test fails if one is missing |
| New window | add it to `configs/features/windows.yaml`; no code |
| Other database for the windows | implement `FeatureRepository` in a new adapter |
| New service | depend on grpc-support, follow the package structure, add the architecture test |

## Not built

- feature-store and rule-engine do not use Kafka yet: no evaluation events, no repair consumer, no updates of reference data. Shadow rules run in the process instead of in a consumer.
- Rules come from files. PostgreSQL, the management API and the scheduled release of a new rule set to running pods are specified only.
- Batch features are read from Redis, but no job writes them yet (Day 8).
- No TLS or authentication between the services. In the cluster this is the task of Istio (Day 10).
- Redis Cluster is supported by the client and the key design. It was tested for slot placement, not against a running cluster.
- customer-profile, reference-data, case-management, notification and analytics are specified, not planned as code.
