# AI usage acknowledgement

Required by section E5 of the brief. This file records where AI assistance was used and what the owner changed, checked or rejected. The owner fills the "owner action" column; it must reflect what actually happened.

| Date | Tool | Used for | Owner action (modified / verified / rejected) |
|---|---|---|---|
| 2026-11-28 | Claude | Reading the brief, drafting the requirements matrix, checklist and inconsistency log, comparing implementation languages | To be completed by owner after review |
| 2026-12-20 | Claude Code | Day 6 close-out: migration plan, check runner, link and diagram export checks, CI workflow, README, status and traceability updates. Plan for Days 7 to 15 | To be completed by owner after review |
| 2026-12-20 | Claude Code | Day 7: rule schema, 20 rules, lifecycle, simulation, shadow mode, monitoring, ADR-010 to ADR-012, Cosmos case, and the Java code of rule-engine, feature-store and the backtest | To be completed by owner after review |
| 2026-12-20 | Claude Code | Day 8: training pipeline and two models on synthetic data, ML documents, risk scoring policy, fallback matrix, decision study, ADR-013 to ADR-015, and the Java code of anomaly-detection and risk-scoring | To be completed by owner after review |
| 2026-12-20 | Claude Code | Day 9: graph schema, Cypher queries and templates, graph policy, sync and maintenance design, ADR-016 and ADR-017, study and latency measurement on synthetic data, and the Java code of graph-analysis | To be completed by owner after review |
| 2026-12-20 | Claude Code | Day 10: security sources, generator and generated policies (Istio, Kubernetes, Kafka, Vault), tests in a cluster and in Vault, reading of PCI DSS, RBI, GDPR and Istio sources, security documents, ADR-018 to ADR-020, and the Java code of card-core and transaction-ingestion | To be completed by owner after review |
| 2026-12-20 | Claude Code | Day 11: comparison of gateway products, gateway sources, generator and Envoy configuration, rate limit script, the Java code of gateway-guard, test with two gateways, flow diagrams, ADR-021 and ADR-022, changes to the security files of Day 10 | To be completed by owner after review |
| 2026-12-21 | Claude Code | Day 12: monitoring sources, generator, checker and tests (promtool, amtool, live alert path), runbooks, dashboards, detection probe, ADR-023 and ADR-024, Target case and demo, metric changes in gateway, guard and gRPC services, Kafka exporter rights | To be completed by owner after review |
| 2026-12-21 | Claude Code | Day 13: log standard, tracing and SLA sources, generator, checker (Day 3 equality as the gate) and container tests (Collector, Fluent Bit), Lua masking, the Java module observability (formatter, masks, span attributes, outbox trace context), changes in all services, Envoy tracer, tracing in the smoke test, ADR-025 and ADR-026, a start-up wait for Neo4j, security log of gateway-guard as fields, detection probe asks again after a degraded answer (ADR-024), fixes to the smoke and gateway tests | To be completed by owner after review |

Policy reminder: AI output is a draft. Every design decision in the final submission must be one the owner can explain without notes.
