# ADR-020: Istio with sidecars, Vault Community, one source for all policies

Status: Accepted (Day 10)
Related: ADR-004, ADR-012, ADR-018, brief pp.14, 35. Design: [service-mesh.md](../10-security/service-mesh.md), [vault.md](../10-security/vault.md)

## Context

The brief asks for Istio and Vault (pp.14, 35). Open were the operating mode, who does retries, which edition of Vault, and how policies for 13 services in four systems (Istio, Kubernetes, Kafka, Vault) stay equal to the contracts.

## Decision

1. **Istio 1.32 with a sidecar per pod.** Strict mTLS everywhere, no exception.
2. **All policies are generated** from the gRPC contracts, the topic list, the routes and one file with zones and stores. Nobody edits a policy by hand.
3. **The mesh never retries.** The default of Istio is two retries. The services retry themselves, once, inside their deadline (ADR-004). Two layers would multiply the calls during an outage.
4. **Network policies in addition to the mesh.** They still hold when a pod has no sidecar.
5. **Databases and Kafka stay outside of the mesh** and use their own TLS and logins. A sidecar only knows the service; the database has to know the user.
6. **Vault Community.** Keys that are used for every payment are held in memory by one service. Keys that are used rarely stay in Vault (Transit).

## Alternatives considered

- **Istio ambient mode.** Less memory and no sidecar restarts. Rules about methods then need a waypoint proxy, one more hop on the decision path. The brief describes sidecars. To be looked at again when the cost of the sidecars is measured: the Day 14 cost model counts them inside 24 vCPU of platform pods per production cluster (ASSUMED), not measured.
- **Linkerd.** Simpler and lighter. The brief names Istio, and the exit control with identities is stronger there.
- **Policies by hand.** 13 services x 4 systems. The first difference would be found by an attacker or by an outage.
- **Retries in the mesh instead of the services.** The mesh does not know how much of the deadline is left, or which call is safe to repeat.
- **Vault Enterprise.** Has Transform, namespaces and replication. None is needed with ADR-018 and one Vault per cell.
- **OpenBao.** The open-source fork of Vault, same API for what is used here. A way out if the licence of Vault (BSL) becomes a problem.
- **Cloud KMS and secret store only.** Less to operate. No short database logins and no certificate per service in one tool, and tied to one cloud.

## Consequences

- Each call passes two proxies. The latency budget has 3 ms for a hop. It is an ESTIMATE; the cluster test ran on one laptop and did not measure it.
- A new call between services needs a line in the contract file. Without it, the call is refused in test and production. This is wanted, and it will surprise people.
- The test in a cluster found two mistakes that the static checks could not see: the DNS pods of Kubernetes have another label than ours, and the sidecar needs a seccomp profile. The test therefore stays. It is started by hand after a change of these files, because it needs 6 GB and a privileged container; CI runs the static checks.
- Istio releases are supported for about 8 months. Somebody has to upgrade the mesh twice a year.
