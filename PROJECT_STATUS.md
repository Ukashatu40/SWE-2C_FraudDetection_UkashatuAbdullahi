# PROJECT_STATUS

Last updated: 2026-12-20

## By day

| Days | Scope | State |
|---|---|---|
| 1 to 3 | Domain, decomposition, C4, SLAs, persistence, migration | Drafted |
| 4 to 6 | Kafka, API contracts, events, sagas, read models, audit | Drafted, checked by scripts |
| 7 to 9 | Rule engine, ML, graph | Not started |
| 10 to 11 | Security, gateway | Not started |
| 12 to 13 | Monitoring, observability | Not started |
| 14 to 15 | Delivery, DR, assembly, presentation | Not started |

## Evidence

- Specifications: `bash samples/event-contracts/run_checks.sh` checks schemas, topics, events, sagas, read models, audit design, gRPC policies, OpenAPI, diagrams, generated documents and links.
- Audit chain: `samples/audit/hash_chain_demo.py` demonstrates tamper detection.
- Latency figures are TARGET, ESTIMATE or SIMULATED. Nothing has been measured, because no service has been built yet.

## Next

1. Day 7: rule engine design, with rule-engine and feature-store as the first running services.
2. Days 8 to 14: the design of each day together with its part of the running platform in `samples/platform/`.
3. Day 15: assembly, rubric review, presentation.

## Open with the owner

- The GitHub repository is public, while the brief is marked private and confidential.
- Hours worked are missing in the daily logs. Dates are missing for Days 1 to 5.
- The owner action column in `docs/AI_USAGE.md` is empty.
- The traceability matrix has not been reviewed against the brief by the owner.
