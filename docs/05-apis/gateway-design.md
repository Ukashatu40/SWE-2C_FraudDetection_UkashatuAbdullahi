# API gateway

Sources: pp.14-15, 31, 35. Decisions: [ADR-021](../adr/ADR-021-edge-proxy.md), [ADR-022](../adr/ADR-022-rate-limiting.md), [ADR-006](../adr/ADR-006-edge-rest-via-grpc-transcoding.md). All routes, limits and times: [gateway-reference.md](gateway-reference.md). Proof: [gateway-test-report.md](gateway-test-report.md).

## Parts

```mermaid
flowchart LR
  C["Client"] -- "TLS 1.3, REST" --> E
  subgraph Pod["Pod api-gateway, at least 6"]
    E["Envoy"] -- "may it pass?<br/>answer known?" --> G["gateway-guard"]
    S["Istio sidecar"]
  end
  E -- gRPC --> S -- mTLS --> X["Services"]
  G -- "limits, 5 s cache" --> R[("Redis B")]
  G -- "token for API keys" --> P["Identity provider"]
  E -- "public keys" --> P
  A["Alertmanager"] -- "fraud rate high" --> G
```

| Task [PDF p.14] | Where |
|---|---|
| TLS 1.3, client certificates | Envoy |
| JWT RS256: signature, issuer, audience, dates | Envoy |
| Scopes and roles, API keys, card number rule | guard |
| Rate limits | guard, counters in Redis ([policy](rate-limiting.md)) |
| Schema check against OpenAPI | guard, before anything is forwarded |
| REST to gRPC and back | Envoy ([rules](gateway-routing.md)) |
| Risk scores for 5 s | guard, Redis |
| Circuit breaker, time limits, retries | Envoy |
| Access log with correlation id | Envoy; refusals also in the security log of the guard |

## From the sources to the running gateway

| Source | Content |
|---|---|
| [routes.yaml](../../configs/gateway/routes.yaml) | path, method, RPC, scopes, time limit, retries, cache |
| [rate-limits.yaml](../../configs/gateway/rate-limits.yaml) | contracts and the five tiers |
| [clients.yaml](../../configs/gateway/clients.yaml) | which client has which contract (examples) |
| [edge.yaml](../../configs/gateway/edge.yaml) | TLS, sizes, breaker exceptions |

The guard reads these files directly. [generate_gateway.py](../../samples/gateway/generate_gateway.py) writes [envoy.yaml](../../configs/gateway/envoy.yaml) from them, and the OpenAPI document takes its limits from them too.

## Order of the checks

Diagram: [06-gateway-decisions.md](../../diagrams/security/06-gateway-decisions.md). Three points are deliberate:

- **A bad token is not refused at once.** Envoy passes it on as "no identity", so that the guard can count it against the address.
- **Limits come before scope and schema.** Requests that will be refused also cost time, so they count.
- **Headers with an identity that a client sends are overwritten.** They cannot be used to pretend to be somebody else.

## Circuit breaker [PDF p.35]

| Part | Setting | Effect |
|---|---|---|
| Calls at once | same number as in the mesh, per service | a slow service cannot use up the gateway |
| Error rate | 50% of at least 20 calls in 10 s | 503 at once for 5 s, then another try |
| Retries | only GET, at most 20% of the open calls | retries cannot make an outage worse |
| Payments | the error rate part is off | see below |

**The circuit for payments never opens on errors.** A circuit breaker is useful when there is another answer. At the gateway there is none for a payment: an open circuit at 50% errors would stop the half that still works. The fallbacks are one level deeper, in risk-scoring ([fallbacks](../14-case-studies/fallbacks.md)). Broken pods are taken out by the mesh. The test confirms it: with 70% errors, the other 30% of the payments get through.

The same breaker exists three times, for three questions: in the services (which answer instead?), in the mesh (which pod is broken?), at the gateway (is this service worth asking?).

## Cache

Only `get-risk-score`, 5 s [PDF p.14], only answers with 200. The key is a hash of client, person, scopes, markets and the whole address. Two callers never share an answer, so the cache cannot show somebody what they may not see. The check of scope and limits happens before the cache is read.

## Failures

| What fails | What happens | Tested |
|---|---|---|
| Redis slow or gone | each pod allows its share of the limits; no cache | yes |
| Guard gone | 503 for all requests of this pod, never unchecked | yes |
| Identity provider gone | known keys are used for 5 minutes, tokens of legacy clients until they end | no |
| A service fails or is slow | 503 at once after the breaker opens | yes |
| Certificate changed | used within seconds, no restart | yes |

## Web application firewall [PCI DSS 6.4.2]

Designed, **not built**: OWASP Core Rule Set in Coraza, as the first filter in Envoy. First in logging mode, then blocking. It is needed for the PCI assessment. What already works without it: strict paths, at most 64 KB, only fields that the schema knows.

## Tests

| Test | Finds |
|---|---|
| [check_gateway.py](../../samples/gateway/check_gateway.py) | differences between sources, contracts and envoy.yaml; 24 planted mistakes |
| `envoy --mode validate` | settings that Envoy does not accept |
| Unit tests of the guard | the decision with the real routes and schemas; the Redis script against the same rules in Java |
| [gateway_test.py](../../samples/gateway/gateway_test.py) | two complete gateways with one Redis and real HTTPS |
| [Smoke test](../../samples/platform/smoke_test.py) | a payment through the gateway and the whole platform |

## Open

- Not tested in the cluster: gateway behind its sidecar, certificates from cert-manager, a real identity provider.
- Throughput. The sizing of 6 pods stays ASSUMED: the cluster test of Day 14 checks releases and failures on one laptop node, not throughput at production scale.
- Security events are in a log. The way into the audit trail (`fraud.audit.events`) is specified only.
- The firewall above.
- Unknown paths get 404 from Envoy without being counted against the address.
