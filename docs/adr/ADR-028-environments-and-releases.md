# ADR-028: Environments are clusters with the same names; Argo CD deploys, Argo Rollouts releases

Status: Accepted (Day 14)
Related: ADR-012, ADR-019, ADR-020, ADR-021, ADR-024, brief pp.16-17, 36. Sources: [services.yaml](../../configs/delivery/services.yaml), [pipeline.yaml](../../configs/delivery/pipeline.yaml). Design: [cicd.md](../11-infrastructure/cicd.md), [deployment.md](../11-infrastructure/deployment.md)

## Context

The brief asks for separate namespaces for development, staging and production (p.16), a pipeline with stage, canary and production steps (p.36), canary releases in steps of 5, 25, 50 and 100% judged by Prometheus and business metrics through Istio, blue-green for the rule engine and rolling updates without message loss for ingestion (p.17).

Day 10 already uses the namespace as part of every identity. A zone is a namespace (fraud-edge, fraud-card, fraud-decision, ...). The mesh principal is `shieldpay.internal/ns/<namespace>/sa/<service>`, the Vault role of a service names its namespace, and the NetworkPolicies select peers by `kubernetes.io/metadata.name`. A namespace per environment (`fraud-decision-staging`) would change every one of these names, so the files tested in staging would not be the files run in production.

Day 10 also split every release between two subsets of an Istio route, rule-engine included. That is a canary, not the blue-green p.17 asks for.

## Decision

1. **An environment is a cluster.** Development, staging and production are separate clusters with the same namespaces and names; production is one cluster per region of a cell (ADR-019). Kustomize overlays change only pods, autoscaling and the cell. What staging tested is byte for byte what production runs, apart from those values. Production card data never shares a cluster with test data (PCI DSS 6.5.3, 6.5.5).
2. **GitOps.** The pipeline never applies to a cluster. It writes the image digest into the overlay of the next environment; Argo CD in each cluster pulls it and undoes changes made by hand (selfHeal). Two ApplicationSets: the zones and policies of Day 10 first, then the services.
3. **Argo Rollouts carries out the release way of each service.**
   - anomaly-detection: canary through the Istio route of Day 10 (subsets stable and canary), 5, 25, 50, 100% with 30-minute pauses. Four analyses run in the background: errors, p99 latency, model time, and the share of high scores, new pods against old ones. One failed measurement aborts the release.
   - rule-engine: blue-green. The new colour starts behind rule-engine-preview; it must answer and have its rule set loaded; a person promotes (four eyes, as for rules). The Service switches in one step, and the old colour stays 30 minutes for an instant switch back.
   - All others: rolling with maxSurge 25% and maxUnavailable 0; a preStop sleep and the drain of ContainerDefaults finish calls in flight.
4. **The Day 10 route of the rule engine has no subsets any more.** Blue-green switches the Service selector, so one route with one destination is right. check_security now rejects a route that splits the rule engine's calls.
5. **Prometheus keeps the pod template hash** of Argo Rollouts as a label, so every analysis compares new pods with old pods in the same query.
6. **An error budget gate** runs before every change to production: canary only above 50% of the budget used, rollbacks and approved fixes only above 100%, nothing when the budget cannot be read.

## Alternatives considered

- **Namespaces per environment in one cluster** (the letter of p.16). Breaks every identity of Day 10 or needs a second set of names per environment, and puts test workloads next to card data. Rejected; the brief's intent, separation, is met more strongly.
- **Flagger.** Also drives Istio canaries, but has no blue-green with a manual promotion step for a Deployment as small as ours, and our analyses would be written twice. Argo Rollouts does both ways in one resource and its analyses are plain PromQL.
- **Canary for the rule engine too.** Rejected (p.17 and Day 7): two rule sets at once give one card two different answers within minutes, which an investigator cannot explain.
- **The pipeline applies with kubectl.** The cluster would then need to trust the pipeline's credentials, and drift by hand would go unseen. Pull-based GitOps needs no inbound credentials to production.

## Consequences

- Four clusters per cell instead of one: staging and development nodes cost about 3,100 to 3,700 USD a month per cell at list prices ([cost model](../11-infrastructure/cost-model.md)).
- A blue-green release of the rule engine needs twice its pods for up to 30 minutes after the switch; the cluster must have room for them (the autoscaler adds nodes).
- The canary of anomaly-detection splits calls by request, not by card: during the 90 minutes of a release, one card can meet old and new software. Model changes remain per card inside the service (ADR-014).
- Argo CD, Argo Rollouts, External Secrets, the OpenTelemetry operator, Kyverno, cert-manager and the Prometheus Adapter must run in every cluster; they are not built here. The local cluster test runs Argo Rollouts and plain Kubernetes only.
