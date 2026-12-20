# gRPC contracts (Day 5)

Sources: pp.6, 14, 25, 31. Labels: [PDF], [ENH], TARGET. Contracts: api-specs/protobuf/fraud/services/v1/. Policies: configs/grpc/service-policies.yaml. Nothing here is MEASURED.

## 1. Principles

- Contracts are proto-first. External REST is generated from the same services by gateway transcoding (ADR-006).
- Internal services are not exposed through the gateway and are reachable only through the mesh (docs/10-security).
- Deadlines are set by the caller from the latency budget and propagate downstream.
- Retries: only on UNAVAILABLE, only for idempotent calls, never on DEADLINE_EXCEEDED, at most 2 attempts on the decision path, always inside the remaining deadline, with full jitter.
- Every RPC names its idempotency key, or says it has none.

## 2. Services

| Service                     | Hosted by             | Exposure | RPCs                        | Basis                        |
| --------------------------- | --------------------- | -------- | --------------------------- | ---------------------------- |
| RuleEngineService           | rule-engine           | internal | Evaluate                    | [PDF p.31]                   |
| AnomalyDetectionService     | anomaly-detection     | internal | Score                       | [PDF p.31]                   |
| GraphAnalysisService        | graph-analysis        | internal | AnalyseRelationships        | [PDF p.31]                   |
| RiskScoringService          | risk-scoring          | internal | ComputeScore                | [PDF p.31]                   |
| CustomerProfileService      | customer-profile      | internal | GetProfile, UpdateProfile   | [PDF p.31]                   |
| FeatureStoreService         | feature-store         | internal | GetFeatures                 | [PDF p.31]                   |
| ReferenceDataService        | reference-data        | internal | GetSnapshot (server stream) | [ENH] cache bootstrap        |
| TransactionIngestionService | transaction-ingestion | external | SubmitTransaction           | [ENH] behind the REST route  |
| DecisionQueryService        | risk-scoring          | external | GetRiskScore                | [ENH] behind the REST route  |
| CaseService                 | case-management       | external | ListCases, DecideCase       | [ENH] behind the REST routes |
| RuleManagementService       | rule-engine           | external | ListRules, CreateRule       | [ENH] behind the REST routes |
| DashboardService            | analytics             | external | GetDashboardMetrics         | [ENH] behind the REST route  |

The six services in the brief are the internal ones. The external ones exist because every transcoded REST route needs a gRPC method behind it. Keeping them separate from the internal services lets the mesh authorise them differently.

## 3. Policy per RPC

Status codes shared by all internal decision-path RPCs: INVALID_ARGUMENT, UNAVAILABLE, DEADLINE_EXCEEDED, INTERNAL. External RPCs add UNAUTHENTICATED, PERMISSION_DENIED and RESOURCE_EXHAUSTED (raised by the gateway or service).

| RPC                                           | Caller                               | Deadline (ms) | Attempts / retried codes                       | Idempotency key       | Extra status codes                      | Fallback if it fails                                                                                            |
| --------------------------------------------- | ------------------------------------ | ------------: | ---------------------------------------------- | --------------------- | --------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| RiskScoringService.ComputeScore               | transaction-ingestion                |            66 | 2 / UNAVAILABLE                                | transaction_id        | none                                    | Engine failures degrade inside risk-scoring. If risk-scoring fails, ingestion returns UNAVAILABLE (fail closed) |
| RuleEngineService.Evaluate                    | risk-scoring                         |            30 | 2 / UNAVAILABLE                                | transaction_id        | none                                    | Skip rules, conservative thresholds, mark degraded                                                              |
| AnomalyDetectionService.Score                 | risk-scoring                         |            25 | 2 / UNAVAILABLE                                | transaction_id        | none                                    | Rules-only with stricter approval threshold [PDF p.25]                                                          |
| GraphAnalysisService.AnalyseRelationships     | risk-scoring                         |            35 | 2 / UNAVAILABLE                                | transaction_id        | none                                    | Proceed without graph, add score margin [PDF p.25]                                                              |
| FeatureStoreService.GetFeatures               | rule-engine, anomaly-detection       |            10 | 2 / UNAVAILABLE                                | transaction_id        | none                                    | Population default values [PDF p.25]                                                                            |
| CustomerProfileService.GetProfile             | transaction-ingestion                |            15 | 2 / UNAVAILABLE                                | card_number_hash      | NOT_FOUND                               | Default profile, is_default_profile set                                                                         |
| CustomerProfileService.UpdateProfile          | case-management                      |           200 | 3 / UNAVAILABLE, backoff 50 ms x2 up to 500 ms | expected_version      | NOT_FOUND, ABORTED, FAILED_PRECONDITION | ABORTED is a version conflict: re-read, never auto-retried                                                      |
| ReferenceDataService.GetSnapshot              | ingestion, rule-engine, risk-scoring |        60,000 | 3 / UNAVAILABLE, backoff 500 ms x2 up to 10 s  | list_id               | NOT_FOUND                               | Start from last known version, else not ready                                                                   |
| TransactionIngestionService.SubmitTransaction | api-gateway                          |           150 | 1 / none                                       | channel_reference     | none                                    | Gateway never retries POST; client retry is safe                                                                |
| DecisionQueryService.GetRiskScore             | api-gateway                          |            50 | 3 / UNAVAILABLE, backoff 10 ms x2 up to 50 ms  | transaction_id        | NOT_FOUND                               | Gateway cache 5 s [PDF p.14]                                                                                    |
| CaseService.ListCases                         | api-gateway                          |           300 | 3 / UNAVAILABLE                                | none (read)           | none                                    | none                                                                                                            |
| CaseService.DecideCase                        | api-gateway                          |           500 | 1 / none                                       | expected_version      | NOT_FOUND, ABORTED, FAILED_PRECONDITION | ABORTED: case changed since read                                                                                |
| RuleManagementService.ListRules               | api-gateway                          |           300 | 3 / UNAVAILABLE                                | none (read)           | none                                    | none                                                                                                            |
| RuleManagementService.CreateRule              | api-gateway                          |           500 | 1 / none                                       | none (not idempotent) | ALREADY_EXISTS                          | INVALID_ARGUMENT carries schema errors                                                                          |
| DashboardService.GetDashboardMetrics          | api-gateway                          |           500 | 3 / UNAVAILABLE                                | none (read)           | none                                    | asOf shows staleness                                                                                            |

## 4. Deadline derivation (enforced by check_grpc_contracts.py)

- Decision path worst case, every deadline hit at once: intake 10 + enrichment deadline 15 + ComputeScore 66 + storing the decision 8 = 99 ms, under the 100 ms ceiling [PDF p.6]. The two writes of ingestion count with their p99.
- ComputeScore needs at least 2 (pre-processing) + 3 (hop) + 35 (slowest engine deadline) + 5 (aggregation) + 20 (persist deadline) = 65 ms. It has 66.
- rule-engine: 30 >= 10 (feature call) + 5 (compute) + 3 (hop) = 18. anomaly-detection: 25 >= 10 + 8 + 3 = 21. graph-analysis: 35 >= 15 + 3 = 18.
- GetProfile (15) equals the enrichment deadline.
- SubmitTransaction 150 < route timeout 180 <= gateway upstream timeout 180 < end-to-end ceiling 200 [PDF p.15].
- Every route timeout is its RPC deadline plus 30 ms (checked: at least 20 ms).

All inputs are TARGET allocations from the latency budget.

## 5. Error model

Errors are google.rpc.Status: a gRPC code, a message and details. Services attach an ErrorInfo detail with a stable reason string and, for INVALID_ARGUMENT, a list of field violations. The gateway converts the code to an HTTP status (docs/05-apis/gateway-routing.md). Every response carries x-correlation-id.

## 6. Open items

- Closed on Day 10: a card number is accepted only with the scope cards:pan and a client certificate ([ADR-018](../adr/ADR-018-card-data-boundary.md)). The field payment_account_reference was added, because it is the only value that all tokens of a card share.
- Closed on Day 7: rule-engine and anomaly-detection both set `record_transaction`; the first call records ([ADR-010](../adr/ADR-010-velocity-counters-at-decision-time.md)).
- UpdateProfile caller: case-management is an assumption (for example marking a compromised device).
- Reference data admin API and audit query API: designed with the audit and reference services (Day 6, Day 10).
- Stable ErrorInfo reason list (Day 6 with the sagas).
