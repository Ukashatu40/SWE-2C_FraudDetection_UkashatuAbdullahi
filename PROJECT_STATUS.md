# PROJECT_STATUS

Last updated: 2026-12-22

## By day

| Days | Scope | State |
|---|---|---|
| 1 to 3 | Domain, decomposition, C4, SLAs, persistence, migration | Drafted |
| 4 to 6 | Kafka, API contracts, events, sagas, read models, audit | Drafted, checked by scripts |
| 7 | Rule engine, Cosmos case | Drafted, checked by scripts; rule-engine and feature-store run |
| 8 | ML, risk scoring, Netflix case | Drafted, checked by scripts; anomaly-detection and risk-scoring run |
| 9 | Graph | Drafted, checked by scripts; graph-analysis runs with Neo4j and Kafka |
| 10 | Security | Drafted, checked by scripts and in a cluster; transaction-ingestion runs with PostgreSQL |
| 11 | Gateway | Drafted, checked by scripts and with two running gateways |
| 12 | Monitoring, Target case | Drafted; every alert tested with promtool, routes with real Alertmanager, dashboards with the running platform |
| 13 | Logging, tracing, SLAs | Drafted, checked by scripts (SLA numbers against Day 3); masks run in Fluent Bit; traces from the gateway to Kafka in the smoke test |
| 14 | CI/CD, deployment, DR, cost | Drafted, checked by scripts; 8 images built and tested below 100 MB; 3 services released and broken on purpose in k3s with Argo Rollouts; cost model recalculated by LibreOffice |
| 15 | Assembly, review, presentation | Drafted: master document, error detection (5 main and 12 further findings), rubric self-review, names checked across 383 files, 14-slide Board deck with notes timed by script, one consolidated PDF of 247 documents |

## Evidence

- Specifications: `bash samples/event-contracts/run_checks.sh` checks schemas, topics, events, sagas, read models, audit design, graph design, security policies, gRPC policies, gateway, OpenAPI, diagrams, generated documents and links.
- Audit chain: `samples/audit/hash_chain_demo.py` demonstrates tamper detection.
- Security: the generated policies run in a Kubernetes cluster with Istio ([report](docs/10-security/mesh-test-report.md)) and in a Vault container.
- Gateway: Envoy with the generated configuration, twice, with one Redis and real HTTPS ([report](docs/05-apis/gateway-test-report.md)).
- Monitoring: 76 alerts with 182 test cases, a test of the whole alert path ([report](docs/12-observability/alerting-test-report.md)), a probe that replays known attacks.
- Observability: log standard with masks in Java, Lua and Python on the same test lines; Collector configurations validated; one trace through gateway, gRPC, outbox and Kafka ([tracing](docs/12-observability/tracing.md)).
- Delivery: images measured ([images](docs/11-infrastructure/images.md)), Kubernetes files validated, a rolling update, a blue-green release and three chaos experiments under load in k3s ([deployment](docs/11-infrastructure/deployment.md)), a cost model in Excel checked against Python ([cost model](docs/11-infrastructure/cost-model.md)).
- Running code: `samples/platform` with 239 tests, a smoke test of six services from the gateway to the graph, a backtest, trained models, a graph study and a decision study on synthetic data. What is missing there is listed in [its README](samples/platform/README.md).
- Latency figures are TARGET, ESTIMATE or SIMULATED, except the first MEASURED ones in the [rule engine design](docs/06-rules/rule-engine-design.md), the [latency budget](docs/03-architecture/latency-budget.md), the [serving design](docs/07-ml/serving.md) and the [graph latency report](docs/08-graph/graph-latency.md). Those come from one laptop and one caller.

## Next

1. Owner review of Day 15, then the commit, the tag and the push.
2. Owner steps the brief asks for: rehearse the deck against the 15 minutes; the video (optional, p.36) is not made; transfer of the repository to ZethetaIntern (p.37).
3. Not built, and said so in the documents: six of the twelve services (customer-profile, reference-data, case-management, notification, analytics, audit-compliance) and the gaps listed in `samples/platform/README.md`, any cloud region, the game day of the failover.

## Open with the owner

- The GitHub repository is public, while the brief is marked private and confidential. The owner will make it private before the submission.
- Hours worked are missing in the daily logs. Dates are missing for Days 1 to 5.
- The owner action column in `docs/AI_USAGE.md` is empty.
- The traceability matrix has not been reviewed against the brief by the owner.
- The rubric self-review asks the owner to confirm how the daily commits were timed: 14 day tags on 8 calendar dates.
