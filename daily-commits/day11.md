# Day 11: Gateway Design

Commit tag: Day11_Gateway_Design
Date: 2026-12-20
Hours worked: [fill]

## Work done

- Gateway sources (routes, limits, clients, edge settings) and a generator for the configuration of Envoy and the reference document. The OpenAPI document takes its limits from the same file
- gateway-guard: scopes, card number rule, five limits, schema check, API keys, 5 s cache
- Circuit breaker per service, with a reason why it never opens for payments
- Rate limiting policy, gateway design, four flow diagrams, ADR-021 (Envoy and guard), ADR-022 (limits)
- A check with 24 planted mistakes, and a test with two real gateways and one Redis, 37 checks
- Security files of Day 10 adapted: the gateway has its own public port, only the monitoring reaches it from inside
- transaction-ingestion counts decisions per client, the signal for the adaptive limit

## Decisions

- Envoy instead of Kong or AWS API Gateway
- The limit of 50 per minute and IP counts only requests without valid credentials. Otherwise no acquirer could work
- 429 when the caller is over its own limit, 503 when the platform is full
- Without Redis each pod allows its share. Without the guard nothing passes
- The fraud rate of the adaptive tier is the share of declined payments, because real labels take 30 to 90 days

## Results

- Two gateways together: 101 of 600 requests pass at a limit of 100/s, 50 of 120 guesses per address
- Time added by the gateway: p50 about 4 ms, p99 about 8 ms (MEASURED, one laptop, one caller)
- One Redis counts 29,000 to 39,000 requests per second (MEASURED, same laptop)
- The cluster test of Day 10 was repeated after the change: 238 combinations, all as designed
- 211 tests and all 25 design checks pass

## Problems

- The cache never stored an answer: it waited for an end-of-stream flag that Envoy does not set for gRPC. Unit tests could not see it, the live test did
- Envoy does not reload plain certificate files. A renewal would have needed a restart. The files are now watched, and the change is tested
- The transcoder printed default values, while the OpenAPI document says that they are left out
- The OpenAPI document named two other identity providers than the mesh. All now come from one file

## Open

- p50 is 4 ms against a target of 3 ms. p99 is inside its target of 10 ms
- One Redis cannot count the 50,000 per second of the global limit
- The web application firewall (PCI DSS 6.4.2) is designed, not built
- Not tested: gateway in the cluster behind its sidecar, a real identity provider, throughput
- Security events of the gateway are in a log, not yet in the audit trail

## Next

- Day 12: dashboards, alerts, runbooks, Target case
