# Test of the policies in a cluster

Written by [mesh_test.py](../../samples/security/mesh_test.py). Kubernetes v1.36.8+k3s1, Istio 1.32.2, one node in Docker on a laptop. The pods carry the real names, service accounts and generated policies. Each pod answers every request, so a refusal can only come from a policy.

**Result: passed.**

| Phase | What was tried | Calls | Expected | Not as designed |
|---|---|---|---|---|
| 1 | Every identity against every method, network open, valid token with all scopes | 238 | 20 allowed, 218 get 403 | 0 |
| 1 | Gateway without a token | 8 | 403 | 0 |
| 1 | Gateway with every scope except the right one | 8 | 403 | 0 |
| 1 | Gateway with a changed signature | 8 | 401 | 0 |
| 1 | Pod without a proxy, plain text | 17 | no answer | 0 |
| 2 | Allowed calls with network policies and limited proxy view | 20 | allowed | 0 |
| 2 | Ports of all services from two pods without a proxy; one wears the label of notification | 52 | closed, except customer-profile for the disguised one | 0 |
| 2 | The disguised pod calls customer-profile over that open port | 1 | no answer: it has no certificate | 0 |
| 3 | 300 requests at once to a pod with a limit of 75 per second | 300 | some get 429 | 81 passed, 219 got 429 |

## What each layer catches

- **Istio** knows who calls and which method. It stops notification from calling the rule engine, the example on p.14.
- **The network policy** knows only pods and ports. It still holds when a pod has no proxy. It cannot tell GetProfile from UpdateProfile.
- The disguised pod shows why both are needed: the network lets it through to customer-profile, and the missing certificate stops it there.

## Not tested

- The exit gateway, because the partners do not exist. Its configuration is only checked by `istioctl analyze`.
- Databases and Kafka in the cluster. Their network policies are checked by the matrix check, not by traffic.
- Ejection of broken pods and the connection pools: chaos experiments CH-01 to CH-03 (docs/13-dr/chaos.md); the local cluster test of Day 14 runs without Istio.
- The tokens come from a test key. The address of the identity provider is replaced, nothing else.
