# ADR-021: Envoy at the edge, with a small decision process next to it

Status: Accepted (Day 11). Confirms ADR-006
Related: ADR-004, ADR-006, ADR-018, ADR-020, ADR-022, brief pp.14-15, 31, 35. Design: [gateway-design.md](../05-apis/gateway-design.md)

## Context

The gateway has to translate REST to gRPC, check JWTs, scopes, API keys and the OpenAPI schema, apply five limits, keep risk scores for 5 s, and add few milliseconds to a payment. The brief names Kong, AWS API Gateway and Envoy (p.14). Day 5 left the product open.

## Decision

1. **Envoy 1.40** as the edge proxy: TLS, client certificates, signature of the JWT, REST to gRPC, time limits, circuit breaker, access log.
2. **gateway-guard**, a small Java process in the same pod, answers two questions of Envoy over its standard interfaces: "may this request pass?" (external authorization) and "is the answer already known?" (external processing). It holds what is special to us: scopes, card number rule, limits, schema, API keys.
3. **The configuration of Envoy is generated** from the routes, the contracts and the limits, like the policies of Day 10. The tested file is the deployed file.
4. **No answer from the guard means 503.** No request passes unchecked.
5. **Own Envoy, not the Istio ingress gateway.** The public port is left out of the sidecar. The sidecar still gives the pod its identity for all calls to the services.
6. **Web application firewall: OWASP Core Rule Set in Coraza**, as a Wasm filter in the same Envoy. Designed, not built.

## Alternatives considered

| Option | Why not |
|---|---|
| Kong | Current versions have no ready open-source image, so it means a licence or own builds. Checking against an OpenAPI document is an Enterprise plugin. The rule about card numbers would still need an own plugin |
| AWS API Gateway | No translation to gRPC. Limits are best effort and start at 10,000 requests per second for the account. Binds the edge to one cloud, while each jurisdiction has its own cell (ADR-019) |
| Istio ingress gateway | The same Envoy, but every filter would be an EnvoyFilter patch, for which Istio promises no compatibility |
| Lua or Wasm inside of Envoy instead of the guard | One call less. Harder to test, and no ready library for OpenAPI. Looked at again if the guard is too slow |
| Own gateway in Java (Spring Cloud Gateway) | All in one language. Then TLS, HTTP/2 and protection against slow clients at the public edge are our own problem |
| Cloud WAF in front | It would have to end TLS, and then the certificate of the client is lost, which card numbers need (ADR-018) |

## Consequences

- The guard is on the path of every request. If all guards of a pod fail, that pod answers 503 and its readiness takes it out.
- The guard is not a 13th service. It has no own data, no own address for clients and is released together with Envoy.
- Two languages of configuration to know: ours and that of Envoy. The generator hides the second one, until something goes wrong.
- The HTTP cache filter of Envoy is marked as not ready for production, so the 5 s cache is in the guard and Redis.
- Measured on a laptop, the gateway adds about 4 ms (p50). See the [test report](../05-apis/gateway-test-report.md).
- Envoy supports a version for about a year, so the edge is upgraded at least once a year.
