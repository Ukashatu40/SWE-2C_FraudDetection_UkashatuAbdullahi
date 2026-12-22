# SWE-2C Real-Time Fraud Detection Microservices Architecture

Zetheta assessment 463549C. Design of a real-time fraud detection platform for the ShieldPay scenario: rules, ML anomaly detection and graph analysis feed one explainable risk score.

**Status:** Days 1 to 15 of 15 are drafted; Day 15 assembles them. See [PROJECT_STATUS.md](PROJECT_STATUS.md).

## Where to start

| If you want to know | Read |
|---|---|
| The whole design in one document | [Master Architecture Document](docs/MASTER_ARCHITECTURE.md); printed with every deliverable: [consolidated PDF](docs/463549C_UkashatuAbdullahi_MasterArchitectureDocument.pdf), [cost model workbook](docs/463549C_UkashatuAbdullahi_CostModel.xlsx) |
| The 15-minute Board presentation | [Deck](presentation/463549C_UkashatuAbdullahi_BoardPresentation.pptx) ([PDF](presentation/463549C_UkashatuAbdullahi_BoardPresentation.pdf)), [speaker notes](presentation/speaker-notes.md) |
| The errors embedded in the brief | [ERROR_DETECTION.md](docs/ERROR_DETECTION.md) |
| How the work scores against the rubric | [Rubric self-review](docs/RUBRIC_SELF_REVIEW.md) |
| What the system looks like | [System context](diagrams/c4/c4-l1-system-context.md), [containers](diagrams/c4/c4-l2-container.md) |
| Why there are 12 services | [Service decomposition](docs/03-architecture/service-decomposition.md) |
| How a decision fits in 100 ms | [Latency budget](docs/03-architecture/latency-budget.md) |
| Why a decision was taken | [Architecture decision records](docs/adr/) |
| Whether the brief is covered | [Requirements traceability](docs/02-requirements/REQUIREMENTS_TRACEABILITY.md) |

## Deliverables by day

| Day | Topic | Documents | Specifications |
|---|---|---|---|
| 1 | Domain | [Glossary](docs/01-domain/glossary.md), [monolith analysis](docs/01-domain/monolith-analysis.md) | [As-is Event Storming](diagrams/event-storming/day01-as-is.md) |
| 2 | Decomposition | [Bounded contexts](docs/03-architecture/bounded-contexts.md), [services](docs/03-architecture/service-decomposition.md), [migration](docs/03-architecture/migration.md) | [Context map](diagrams/ddd/context-map.md), [C4 level 1](diagrams/c4/c4-l1-system-context.md) |
| 3 | C4, SLAs, persistence | [SLAs](docs/03-architecture/sla.md), [latency budget](docs/03-architecture/latency-budget.md), [persistence](docs/03-architecture/persistence.md) | [C4 levels 2 and 3](diagrams/c4/) |
| 4 | Kafka | [Topology](docs/04-events/kafka-topology.md), [schemas](docs/04-events/event-schemas.md), [registry](docs/04-events/schema-registry.md), [DLQ](docs/04-events/dlq-strategy.md) | [Topics](configs/kafka/topics.yaml), [event schemas](api-specs/protobuf/fraud/events/v1/) |
| 5 | API contracts | [gRPC](docs/05-apis/grpc-contracts.md), [gateway routing](docs/05-apis/gateway-routing.md), [authentication](docs/05-apis/auth.md), [contact resolution](docs/05-apis/contact-resolution.md) | [OpenAPI](api-specs/openapi/fraud-api.v1.yaml), [services](api-specs/protobuf/fraud/services/v1/), [RPC policies](configs/grpc/service-policies.yaml) |
| 6 | Events, sagas, CQRS, audit | [Event catalogue](docs/04-events/event-catalogue.md), [sagas](docs/04-events/sagas.md), [read models](docs/04-events/cqrs-read-models.md), [consistency register](docs/04-events/consistency-register.md), [audit service](docs/06-compliance/audit-service-design.md) | [Event model](configs/events/event-model.yaml), [Event Storming](diagrams/event-storming/00-overview.md), [saga diagrams](diagrams/sequence/) |
| 7 | Rule engine | [Design](docs/06-rules/rule-engine-design.md), [catalogue](docs/06-rules/rule-catalogue.md), [lifecycle and versions](docs/06-rules/lifecycle-and-versions.md), [simulation](docs/06-rules/simulation.md), [shadow mode](docs/06-rules/shadow-mode.md), [monitoring](docs/06-rules/monitoring.md), [Cosmos Bank case](docs/14-case-studies/cosmos.md) | [Rule schema](configs/rules/rule.schema.json), [20 rules](configs/rules/catalogue/), [running services](samples/platform/README.md) |
| 8 | ML, risk scoring, fallbacks | [Serving](docs/07-ml/serving.md), [registry and pipeline](docs/07-ml/registry.md), [feature store](docs/07-ml/feature-store.md), [monitoring](docs/07-ml/monitoring.md), [champion and challenger](docs/07-ml/champion-challenger.md), [risk scoring](docs/09-risk-scoring/risk-scoring-design.md), [fallback of every service](docs/14-case-studies/fallbacks.md), [Netflix case](docs/14-case-studies/netflix.md) | [ML settings](configs/ml/), [scoring policy](configs/risk-scoring/policy.yaml), [model report](docs/07-ml/model-report.md), [decision study](docs/09-risk-scoring/decision-study.md) |
| 9 | Graph analysis | [Design](docs/08-graph/graph-design.md), [schema](docs/08-graph/schema.md), [queries with results](docs/08-graph/queries.md), [templates](docs/08-graph/templates.md), [synchronisation](docs/08-graph/sync.md), [pruning and maintenance](docs/08-graph/maintenance.md) | [Cypher files and policy](configs/graph/), [study](docs/08-graph/graph-study.md), [latency](docs/08-graph/graph-latency.md) |
| 10 | Security | [Service mesh](docs/10-security/service-mesh.md), [communication matrix](docs/10-security/comm-matrix.md), [encryption](docs/10-security/encryption.md), [keys in Vault](docs/10-security/vault.md), [PCI DSS mapping](docs/10-security/pci-dss-mapping.md), [compliance by jurisdiction](docs/10-security/compliance.md) | [Istio](configs/istio/), [network policies](configs/kubernetes/network-policies/), [Vault](configs/vault/), [sources](configs/security/), [test in a cluster](docs/10-security/mesh-test-report.md) |
| 11 | Gateway | [Design](docs/05-apis/gateway-design.md), [rate limiting](docs/05-apis/rate-limiting.md), [reference](docs/05-apis/gateway-reference.md), [authentication](docs/05-apis/auth.md), [test report](docs/05-apis/gateway-test-report.md) | [Sources and Envoy configuration](configs/gateway/), flows for [machines](diagrams/security/03-auth-machine.md), [people](diagrams/security/04-auth-person.md) and [API keys](diagrams/security/05-auth-api-key.md), [decisions](diagrams/security/06-gateway-decisions.md) |
| 12 | Monitoring, Target case | [Monitoring design](docs/12-observability/monitoring-design.md), [alerting](docs/12-observability/alerting.md), [alerts](docs/12-observability/alerts.md), [dashboards](docs/12-observability/dashboards.md), [runbooks](docs/12-observability/runbooks/README.md), [metrics](docs/12-observability/metrics.md), [Target case](docs/14-case-studies/target.md) | [Sources](configs/monitoring/), [Prometheus and Alertmanager](configs/prometheus/), [Grafana](configs/grafana/), [alert path](diagrams/observability/alert-path.md), [alerting test](docs/12-observability/alerting-test-report.md) |
| 13 | Logging, tracing, SLAs | [Logging standard](docs/12-observability/logging.md), [tracing](docs/12-observability/tracing.md), [SLA specification](docs/12-observability/sla.md), [ADR-025](docs/adr/ADR-025-tail-sampling.md), [ADR-026](docs/adr/ADR-026-log-standard.md) | [Sources](configs/observability/), [Collector](configs/otel/), [Fluent Bit and Elasticsearch](configs/logging/), [trace path](diagrams/observability/trace-path.md) |
| 14 | CI/CD, deployment, DR, cost | [CI/CD](docs/11-infrastructure/cicd.md), [deployment](docs/11-infrastructure/deployment.md), [images](docs/11-infrastructure/images.md), [cost model](docs/11-infrastructure/cost-model.md) ([workbook](docs/11-infrastructure/cost-model.xlsx)), [DR plan](docs/13-dr/dr-plan.md), [failover runbook](docs/13-dr/failover-runbook.md), [chaos experiments](docs/13-dr/chaos.md), [ADR-027](docs/adr/ADR-027-images.md), [ADR-028](docs/adr/ADR-028-environments-and-releases.md), [ADR-029](docs/adr/ADR-029-failover-and-error-budget.md) | [Sources](configs/delivery/), [Kubernetes](samples/kubernetes/), [Helm chart](samples/helm/), [pipeline](.github/workflows/delivery.yml), [deployment diagrams](diagrams/deployment/) |
| 15 | Assembly, review, Board | [Master Architecture Document](docs/MASTER_ARCHITECTURE.md), [error detection](docs/ERROR_DETECTION.md), [rubric self-review](docs/RUBRIC_SELF_REVIEW.md), [Board presentation](presentation/463549C_UkashatuAbdullahi_BoardPresentation.pptx) with [notes](presentation/speaker-notes.md) | [Outline of the submission](configs/assembly/master.yaml), [names checked across documents](configs/assembly/consistency.yaml), [consolidated PDF](docs/463549C_UkashatuAbdullahi_MasterArchitectureDocument.pdf) |

Daily logs are in [daily-commits/](daily-commits/). Problems found in the brief are in the [inconsistency log](docs/02-requirements/PDF_INCONSISTENCY_LOG.md), with final findings in [ERROR_DETECTION.md](docs/ERROR_DETECTION.md). AI use is recorded in [AI_USAGE.md](docs/AI_USAGE.md).

## Checking the design

The YAML files in `configs/` are the source of truth. Scripts check them against each other and generate several documents and diagrams from them, which say so in their first lines.

```bash
python3 -m venv .venv && source .venv/bin/activate
pip install -r samples/requirements.txt
npm ci --omit=dev --prefix samples/event-model
npm ci --omit=dev --prefix samples/assembly
bash samples/event-contracts/run_checks.sh
```

The submission files are built from the documents (Day 15), in this order:

```bash
python samples/assembly/assemble.py                  # generated sections of the master document, the named workbook
docker build -t swe2c/impress:local samples/assembly/libreoffice
node samples/assembly/build_deck.cjs --pdf           # Board deck, speaker notes, deck PDF (fails above 15 minutes)
node samples/assembly/build_pdf.mjs                  # consolidated PDF, with Chrome; writes docs/submission-manifest.json
```

With Docker it also checks the Istio files, the Vault policies, the configuration of Envoy and of the OpenTelemetry Collector, and runs the log masks inside Fluent Bit. `python samples/security/mesh_test.py` runs the policies in a small cluster (about 3 minutes). `python samples/gateway/gateway_test.py` sends HTTPS requests through two gateways (about 1 minute, needs `mvn install` in `samples/platform` and `JAVA` set to a Java 25). `python samples/monitoring/alerting_test.py` sends alerts through real Prometheus and Alertmanager (about 5 minutes). `samples/platform/smoke.sh --dashboards` shows the running platform in Grafana and takes the pictures. `samples/platform/smoke.sh` runs every service with the OpenTelemetry agent, a Collector and Jaeger, and checks one trace from the gateway to Kafka.

## Labels

- **[PDF]** required by the brief. **[ENH]** beyond the brief.
- **TARGET** a goal, **ESTIMATE** reasoned, **ASSUMED** an input I chose, **SIMULATED** from a model, **MEASURED** from a run.
