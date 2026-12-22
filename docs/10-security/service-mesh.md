# Service mesh

Sources: pp.14, 16, 17, 35. Decision: [ADR-020](../adr/ADR-020-mesh-and-keys.md). Who may call whom: [comm-matrix.md](comm-matrix.md). Proof: [mesh-test-report.md](mesh-test-report.md).

## From the contracts to the policies

```mermaid
flowchart LR
  A["gRPC policies<br/>callers, deadlines"] --> M["Model in<br/>security_lib.py"]
  B["Topics<br/>producers, consumers"] --> M
  C["Routes<br/>scopes"] --> M
  D["mesh.yaml<br/>zones, stores, partners"] --> M
  M --> I["Istio"]
  M --> N["Network policies"]
  M --> K["Kafka permissions"]
  M --> V["Vault policies"]
  M --> X["Matrix and diagram"]
  I --> T["Static check and<br/>test in a cluster"]
  N --> T
```

A caller that is added to [service-policies.yaml](../../configs/grpc/service-policies.yaml) gets its permission in all four systems. A caller that is removed there loses it.

## What the files do

| File | Content | Page |
|---|---|---|
| [00-install.yaml](../../configs/istio/00-install.yaml) | mesh settings: unknown addresses are refused, TLS 1.3, no retries, access log, the network is prepared by a CNI plugin, so pods need no extra rights | 14 |
| [01-mesh-security.yaml](../../configs/istio/01-mesh-security.yaml) | PeerAuthentication STRICT for all, AuthorizationPolicy that allows nothing | 14, 35 |
| [02-gateway.yaml](../../configs/istio/02-gateway.yaml) | who may reach the gateway from inside: only the monitoring. The public port belongs to the Envoy of the gateway ([ADR-021](../adr/ADR-021-edge-proxy.md)) | 14 |
| [03-egress.yaml](../../configs/istio/03-egress.yaml) | the only exit, with a list of names per service | enhancement |
| [services/](../../configs/istio/services) | per service: RequestAuthentication, AuthorizationPolicy, DestinationRule, VirtualService, Sidecar, limit per pod | 14, 35 |
| [foundation.yaml](../../configs/kubernetes/foundation.yaml), [network-policies/](../../configs/kubernetes/network-policies) | zones, identities, second lock below the mesh | enhancement |

## Three locks for one call

The example of the brief is a notification service that tries to call the rule engine (p.14).

| Lock | Where | What it knows | What it does not see |
|---|---|---|---|
| Sidecar of the caller | caller | which addresses this service needs | a caller without a sidecar |
| Network policy | kernel | pods and ports | methods |
| AuthorizationPolicy | sidecar of the callee | identity, method, scope of the user | traffic that never reaches it |

In the cluster test a pod without a sidecar wears the label of notification. The network lets it through to customer-profile, because notification may call it. It stops there, because it has no certificate.

## Traffic

| Setting | Value | Reason |
|---|---|---|
| Load balancing | least requests | gRPC keeps a connection open. Without the mesh, one pod would get all calls of a connection |
| Open calls | rate x deadline / pods x 2 | no call lives longer than its deadline, so more means an overload |
| Time-out | deadline of the application + 3 ms | the application knows the fallback, the mesh does not. It is the safety net |
| Retries | 0 | the application retries once, with the rest of its deadline. Mesh retries on top would multiply the load of an outage |
| Ejection | 5 gateway errors in a row, 30 s, at most 50% of the pods | a pod that is gone, not one that is slow. If all fail, the cause is elsewhere |
| Limit per pod | 3 x its share of the peak | last protection. Limits per client are in the gateway ([policy](../05-apis/rate-limiting.md)) |

p.14 lists retries with backoff and circuit breaking as tasks of the mesh. Both exist, but in the application ([fallbacks](../14-case-studies/fallbacks.md)), because only it knows the remaining time and the answer to give instead. The mesh adds what the application cannot see: which pod is broken.

## Releases

| Service | Way | Why |
|---|---|---|
| rule-engine | blue-green: the Service switches all calls at once | two rule sets at once would give one customer two answers [p.17] |
| anomaly-detection | canary 5, 25, 50, 100% of the calls | for new **software** [p.16] |
| new **model** | not in the mesh | the share is chosen per card in the service, so one card always gets the same model ([ADR-014](../adr/ADR-014-ensemble-and-explanation.md)) |
| others | rolling | no second version of a decision |

The canary weights are 100 and 0 in the files. Argo Rollouts moves them in steps of 5, 25, 50 and 100%, and goes back when the analysis fails; blue-green has no weights, it switches the selector of the rule-engine Service. Figures and steps: [CI/CD](../11-infrastructure/cicd.md) (Day 14).

## The user behind the call

The gateway checks the token and forwards it. The sidecar of the called service checks it again and needs the right scope for the method. Then it removes the token and passes four values as headers: client, subject, scopes, markets. The service trusts them, because only the gateway can reach it and the sidecar overwrites headers with these names.

Inside the platform no user token travels. risk-scoring calls rule-engine as risk-scoring.

## Tests

| Test | What it can find |
|---|---|
| [check_security.py](../../samples/security/check_security.py) | any difference between the policies and the contracts; 18 planted mistakes must be found |
| `istioctl analyze` and `validate` | fields that do not exist, references that lead nowhere |
| [mesh_test.py](../../samples/security/mesh_test.py) | what happens with real traffic in a cluster, about 3 minutes |

The cluster test was needed. It found two mistakes that both other tests had passed: the DNS pods carry the label `k8s-app`, so every name lookup was blocked, and the injected sidecar violated the pod security level of the zones.

## Open

- The exit gateway is checked by `istioctl` only, because the partners do not exist.
- The time that the sidecars add is not measured. The budget has 3 ms per hop (ESTIMATE).
- Figures for pods, pools and limits stay ASSUMED: the cluster test of Day 14 checks releases and failures on one laptop node, not throughput at production scale.
- The rate limit of a pod uses an EnvoyFilter. Istio does not promise that these stay compatible, so it has to be tested at each upgrade.
