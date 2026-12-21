# Rate limiting policy

Sources: pp.14, 15, 35. Decision: [ADR-022](../adr/ADR-022-rate-limiting.md). Numbers as data: [rate-limits.yaml](../../configs/gateway/rate-limits.yaml), as tables: [gateway-reference.md](gateway-reference.md).

## The five tiers

| Tier | Counts | Protects against | Limit | Answer |
|---|---|---|---|---|
| 1 per merchant | valid requests of one client | one client using up the platform | 1,000/s large acquirer, 100/s small merchant [PDF p.14]; issuer and legacy ASSUMED | 429 |
| 2 per IP | requests **without** valid credentials | guessing of tokens and keys | 50/min [PDF p.14] | 429 |
| 3 per endpoint | all clients together; people also one by one | overload of one service | three times the design peak; people 20 to 120/min (ASSUMED) | 503, for a person 429 |
| 4 global | all requests with valid credentials | overload of the platform | 50,000/s [PDF p.15] | 503 |
| 5 adaptive | changes tier 1 | a client under attack | half of tier 1 while the fraud rate is above 5% [PDF p.15] | 429 |

"Merchant" in the brief is the party with the contract. It can be an acquirer with thousands of shops. The single shop inside a payment is watched by the rule engine (rules VEL).

### Why the limit per address does not count valid clients

A large acquirer may send 60,000 payments per minute, and they come from a few addresses. With 50 per minute and address it could not work ([log](../02-requirements/PDF_INCONSISTENCY_LOG.md), no. 12). So the address counts only what has no valid credentials. Both numbers of the brief hold, for different things.

### Why tier 4 is far above the peak

The design peak is 3,000 payments per second, tier 3 allows 9,000. 50,000 is never reached by payments. It stops the sum of all clients. Requests without valid credentials are stopped per address only: an attack from very many addresses is the task of the network provider (DDoS protection), not of these counters.

## Headers

Every answer has the numbers of the caller's **own** limit [PDF p.15]. Limits of others are not shown.

| Header | Meaning |
|---|---|
| `X-RateLimit-Limit` | requests in the window, after the adaptive factor |
| `X-RateLimit-Remaining` | what is left |
| `X-RateLimit-Reset` | seconds until the window ends |
| `Retry-After` | only with 429 and 503: waiting this long is enough for one request |

A client should repeat with `Retry-After` plus a random part. For payments it repeats the same `channelReference`, so nothing is counted twice.

## How it counts

Sliding window: used = this window + previous window x the part of it that is still inside. Example with 100/s: 100 requests in the last second, now 0.3 s later: 100 x 0.7 = 70 used, 30 free.

| Case | Result (tested) |
|---|---|
| 100 at the end of a second, 100 at the start of the next | the second 100 are refused. With a fixed window all 200 would pass |
| 2,000 requests at the same moment, limit 100 | exactly 100 pass |
| two gateways, 600 requests in less than a second, limit 100/s | 100 to 101 per window pass, over both together |
| worst case inside one second | between 150 and 200 at a limit of 100, after a burst and then steady traffic |

## When Redis is slow or gone

After 5 ms the pod counts alone and allows limit / 6 (number of pods). Payments go on.

- If clients are spread unevenly over the pods, a client gets less than its contract.
- If Redis is only slow, a request can be counted there and locally. At worst one more limit passes in total.
- The adaptive factor does not apply.

Each such request is counted in `gateway_counted_locally_total`, for the alert `RateLimiterCountsLocally` (P2).

## The adaptive tier

```mermaid
sequenceDiagram
  participant I as transaction-ingestion
  participant P as Prometheus
  participant A as Alertmanager
  participant G as any gateway-guard
  participant R as Redis
  I->>P: decisions per client
  P->>A: share of declines above 5% for 5 min, at least 200 payments
  A->>G: ClientFraudRateHigh, client
  G->>R: factor 0.5 for 10 minutes
  Note over G,R: from now on every gateway uses half of the limit
  A->>G: again every 5 minutes, or resolved
  G->>R: remove the factor
```

- **The fraud rate is measured as the share of declined payments.** The real rate is known after 30 to 90 days, when chargebacks arrive. The share of declines is known at once. It is wrong when the rules are wrong: a bad rule would also halve the limits of good clients. That is why the factor never goes below one half and why every change is in the security log.
- It ends below 3%, not at 5%, so that it does not jump (ASSUMED).
- The metric, the alert `ClientFraudRateHigh` and the reaction of the gateway are built and tested ([alerting test](../12-observability/alerting-test-report.md)).

## How much one Redis can count

All limits of a request are counted in one script on one primary.

| Connections | Requests counted per second | p50 |
|---:|---:|---:|
| 10 | 29,000 | 0.3 ms |
| 50 | 39,000 | 1.1 ms |

MEASURED on a laptop, inside one container, without a network ([limiter_capacity.sh](../../samples/gateway/limiter_capacity.sh)).

- Enough for the design peak of 3,000 and for the 9,000 that tier 3 allows.
- **Not enough for the 50,000 of tier 4.** On this machine Redis would be full first, the calls would take more than 5 ms, and the pods would count alone. The platform stays protected, but by the local shares. Before real traffic comes near 30,000 per second, the counters have to be split: clients over several primaries, and tier 4 counted per pod.

## How to change it

| Change | Steps |
|---|---|
| Limit or contract | edit `rate-limits.yaml`, run the generators, roll out the gateway |
| New client | register at the identity provider, add to `clients.yaml`. Until then it has the smallest contract |
| New route | add it to `routes.yaml` and give it a limit. Without one, the guard does not start |
