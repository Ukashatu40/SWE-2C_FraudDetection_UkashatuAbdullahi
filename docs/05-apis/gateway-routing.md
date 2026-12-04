# Gateway routing and request transformation (Day 5)

Sources: pp.14-15, 31. Machine-readable form: configs/gateway/routes.yaml (checked against the proto annotations). Gateway product and rate limit numbers are decided on Day 11.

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
5. The gateway sets the gRPC deadline from the route timeout minus its own overhead.
6. Headers forwarded upstream: authorization (the mesh verifies the JWT again), traceparent, x-correlation-id (generated when absent), x-client-id. Headers returned: x-correlation-id and x-ratelimit-limit, -remaining, -reset [PDF p.15].
7. Authorisation by query: a get-risk-score request with include_explanation=true additionally needs risk:explain, otherwise PERMISSION_DENIED.
8. Cache key for get-risk-score: transaction_id, include_explanation and whether the caller holds risk:explain, so a response with an explanation cannot be served to a caller without the scope.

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

## 4. To verify on Day 11 before choosing the gateway

- Transcoding support in the chosen gateway for repeated enum query parameters, 64-bit integers as strings, and the `body: "*"` mapping with path fields.
- Whether Kong's grpc-gateway plugin is available in the edition you deploy, or whether Envoy's gRPC-JSON transcoder is used instead.
- Custom cache keys that include a scope check.
- Request validation against OpenAPI at the edge.
- Adaptive rate limiting backed by Redis instance B.
