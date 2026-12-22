# Case: resilience patterns of Netflix

Source: p.25. The figures about Netflix come from the brief and were not checked. Result for every service: [fallbacks.md](fallbacks.md).

| Pattern | For this platform | Why |
|---|---|---|
| Circuit breaker (Hystrix, Resilience4j) | **Resilience4j**, in every call on the decision path | Hystrix has been in maintenance mode since 2018. Settings in [service-policies.yaml](../../configs/grpc/service-policies.yaml): 50% errors over 10 seconds [PDF], at least 20 calls, 5 seconds open, then 10 trial calls |
| Edge proxy (Zuul, Spring Cloud Gateway) | Envoy with gateway-guard ([ADR-021](../adr/ADR-021-edge-proxy.md)), not Zuul | one entry for authentication, limits and routing. Business rules stay out of it |
| Discovery (Eureka) | **Kubernetes Services and DNS** | a second registry beside Kubernetes could disagree with it. gRPC keeps long connections, so plain DNS balancing sends everything to a few pods; the [service mesh](../10-security/service-mesh.md) balances each request |
| Chaos Monkey, Latency Monkey, Chaos Gorilla | 8 experiments in [chaos.md](../13-dr/chaos.md), 3 of them run in a local cluster | the smoke test is the first step: it stops services and checks the decision |

## What the circuit breaker adds

A deadline already limits each call. Without a breaker, 3,000 decisions per second would still each wait 25 ms for a model service that is down, and would keep hitting it while it restarts.

- A time-out counts as a failure. A rejected request (`INVALID_ARGUMENT`) does not, because the mistake is ours.
- Each pod has its own breaker. Shared state would be one more dependency.
- **It needs time after a healthy period.** It opens when half of the calls in the window failed. With a steady load that takes about 5 seconds; in the smoke test it took 4.2 seconds (MEASURED). Until then the deadline protects the caller.
- An open circuit is not an outage for the customer: the decision uses the fallback at once.

## Failing open or closed

| Failure | Choice | Reason |
|---|---|---|
| One engine | open, with stricter limits | better a weaker decision than none |
| All engines | step-up for everybody | nothing is known, and declining everybody would be an outage |
| risk-scoring or ingestion | closed | nobody else may decide |

The accuracy column in the matrix shows why this must be measured. The first limits looked strict, but without feature-store the platform approved two thirds of the fraud ([ADR-015](../adr/ADR-015-score-aggregation-and-fallback-limits.md)).
