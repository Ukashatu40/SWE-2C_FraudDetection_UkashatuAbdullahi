# Gateway routing and request transformation (Day 5)

Sources: pp.14-15, 31. Machine-readable form: configs/gateway/routes.yaml (checked against the proto annotations). Product and settings: [gateway-design.md](gateway-design.md). Limits: [rate-limiting.md](rate-limiting.md).

## 1. Routing table

| Route              | REST                                                 | gRPC method                                   | Scopes                                                   | Rate limit tiers                         | Timeout (ms) | Gateway retries | Cache          |
| ------------------ | ---------------------------------------------------- | --------------------------------------------- | -------------------------------------------------------- | ---------------------------------------- | -----------: | --------------: | -------------- |
| submit-transaction | POST /api/v1/transactions                            | TransactionIngestionService.SubmitTransaction | transactions:submit                                      | merchant, IP, endpoint, global, adaptive |          180 |               0 | none           |
| get-risk-score     | GET /api/v1/transactions/{transaction_id}/risk-score | DecisionQueryService.GetRiskScore             | risk:read (+ risk:explain when include_explanation=true) | merchant, IP, endpoint, global, adaptive |           80 |               2 | 5 s [PDF p.14] |
| list-cases         | GET /api/v1/cases                                    | CaseService.ListCases                         | cases:read                                               | IP, endpoint, global                     |          330 |               2 | none           |
| decide-case        | PUT /api/v1/cases/{case_id}/decision                 | CaseService.DecideCase                        | cases:decide                                             | IP, endpoint, global                     |          530 |               0 | none           |
| list-rules         | GET /api/v1/rules                                    | RuleManagementService.ListRules               | rules:read                                               | IP, endpoint, global                     |          330 |               2 | none           |
| create-rule        | POST /api/v1/rules                                   | RuleManagementService.CreateRule              | rules:write                                              | IP, endpoint, global                     |          530 |               0 | none           |
| dashboard-metrics  | GET /api/v1/dashboard/metrics                        | DashboardService.GetDashboardMetrics          | dashboard:read                                           | IP, endpoint, global                     |          530 |               2 | none           |

Authentication schemes per route: OAuth 2.0 client credentials for machine clients, OpenID Connect JWT for people, API key only on submit-transaction for legacy integrations (ASSUMED) [PDF p.14]. Scope to role mapping: docs/05-apis/auth.md.

## 2. Transformation rules

1. JSON to protobuf uses the standard proto3 JSON mapping: lowerCamelCase field names, 64-bit integers as strings, enums as their names, timestamps as RFC 3339.
2. Path parameters map to the request field of the same name. For GET requests, query parameters map to the remaining fields. Repeated fields (status, priority) repeat the parameter.
3. For POST and PUT, the JSON body maps to the whole request message (`body: "*"`), except fields filled from the path.
4. The request is validated against the OpenAPI schema before forwarding [PDF p.14].
5. The gateway sends the deadline of the contract (`grpc-timeout`) and waits 30 ms longer itself, so the service gives up first.
6. Headers forwarded upstream: authorization (the mesh verifies the JWT again), traceparent, x-correlation-id (generated when absent), x-client-id. Headers returned: x-correlation-id and x-ratelimit-limit, -remaining, -reset [PDF p.15].
7. Authorisation by query: a get-risk-score request with include_explanation=true additionally needs risk:explain, otherwise PERMISSION_DENIED.
8. Cache key for get-risk-score: client, person, scopes, markets, path and query. Two callers never share an answer, so nobody gets an explanation or a score without the right.
9. Fields that the contract does not know are refused, in the body and in the query. A client that sends a CVV learns it at once.
10. Fields with default values (0, false, empty) are left out of the answer, as the OpenAPI document says.

## 3. Error mapping

| gRPC code                             | HTTP status |
| ------------------------------------- | ----------: |
| OK                                    |         200 |
| INVALID_ARGUMENT, FAILED_PRECONDITION |         400 |
| UNAUTHENTICATED                       |         401 |
| PERMISSION_DENIED                     |         403 |
| NOT_FOUND                             |         404 |
| ALREADY_EXISTS, ABORTED               |         409 |
| RESOURCE_EXHAUSTED                    |         429 |
| INTERNAL                              |         500 |
| UNAVAILABLE                           |         503 |
| DEADLINE_EXCEEDED                     |         504 |

Body: google.rpc.Status JSON with code, message and details.

## 4. Questions of Day 5, answered on Day 11

| Question | Answer |
|---|---|
| Repeated enum parameters, 64-bit integers as strings, `body: "*"` with path fields | work in the transcoder of Envoy, tested ([report](gateway-test-report.md)) |
| Kong or Envoy | Envoy ([ADR-021](../adr/ADR-021-edge-proxy.md)) |
| Cache key with the rights of the caller | own key in gateway-guard, tested |
| Validation against OpenAPI at the edge | in gateway-guard, tested |
| Adaptive limit with Redis | one factor per client in Redis, tested over two gateways |
