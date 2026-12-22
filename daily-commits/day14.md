# Day 14: CI/CD Pipeline and Deployment Strategy

Commit tag: Day14_CICD_Deployment
Date: 2026-12-21
Hours worked: [fill]

## Work done

- Five sources in `configs/delivery/`: services (build, pods, resources, autoscaling, release way per service), pipeline (seven stages of p.36, the analyses of a release, the budget gate, the tools with versions), regions (three cells with a second region each, the replication of every store, DNS, the failover step by step, the budget), chaos (8 experiments) and cost (prices, volumes, assumptions, ROI, build vs buy)
- A generator writes the 8 Dockerfiles, `samples/kubernetes` (base and 5 overlays: development, staging, production per cell), the Argo Rollouts analyses, the Helm chart of rule-engine (bonus of p.40), the GitHub workflow, the documents of `docs/11-infrastructure` and `docs/13-dr` and three deployment diagrams. 40 files
- A checker with 29 planted mistakes: tiers against the brief, the decision path and the SLA of Day 13; release ways; every analysis and chaos query against the metrics of Day 12; partitions against the pods; secrets; images; DR (India stays in India, steps add up to the target, detection equals the health check, MirrorMaker translates offsets); the pipeline stages; expand-contract for database migrations
- Images: a jlink runtime, TrimJars (native code of other platforms removed, large generated jars cut to the classes used, ONNX library moved out of the jar), distroless, user 1000, HEALTHCHECK without a shell. An image test builds every image, checks size, user, labels, ports and the absence of a shell, starts it read-only with its real stores, calls its gRPC method, lints, scans and writes an SBOM
- The error budget gate of the pipeline (canary only above 50%, rollbacks only above 100%, nothing when Prometheus cannot be read) with 12 tests against a stand-in API
- A cluster test: k3s with Argo Rollouts, the Day 10 namespaces, Services and NetworkPolicies, the development overlay of feature-store, rule-engine and risk-scoring, a client calling risk-scoring without pause: rolling update, blue-green release, CH-01, CH-02, CH-06
- Cost model in Excel (8 sheets, 827 formulas, inputs in blue, every input labelled), recalculated by LibreOffice in a container and compared with an independent Python computation; prices from the AWS price list files
- graph-analysis upkeep as a CronJob (profile `upkeep`, `UpkeepJob`); `ContainerDefaults` for every service (`/healthz` and `/readyz` on the HTTP port, calls in flight finish after SIGTERM)
- DR plan, failover runbook (detection, decision matrix, execution, verification, rollback), chaos catalogue, ADR-027 (images), ADR-028 (environments and releases), ADR-029 (failover and the error budget)
- The remarks left for Day 14 in earlier days are closed: tiers, stand-in processing, the failover against the budget, MirrorMaker, Kafka version and brokers, CronJobs, blue-green of the service, memory dumps in the card zone, PCI DSS 5.2.1 and 6.3.3, the Kubernetes and Vault audit logs, gitops and cost metrics, the Neo4j licence in the cost model

## Decisions

- Environments are separate clusters with the same namespace names: the identities of Day 10 contain the namespace, so staging tests the very files production runs (ADR-028)
- Argo Rollouts: canary for anomaly-detection (5, 25, 50, 100%, four analyses comparing new with old pods), blue-green with a manual promotion for rule-engine, rolling with maxUnavailable 0 for the rest. The Istio route of rule-engine has no subsets any more
- The 100 MB of p.16 is measured compressed, as a registry stores it; the unpacked size is shown next to it (ADR-027)
- Every service that answers on the decision path is tier 1, not only the three of p.17
- Warm standby in a second region of the same jurisdiction; Mumbai to Hyderabad, not Singapore (RBI)
- A failover counts against the error budget: 155 s (ESTIMATE) of 4.32 minutes, after which releases are canary only (ADR-029)
- Stand-in processing by the card network with low limits is recommended for the case that a whole cell cannot decide; the issuer decides
- A destructive migration is allowed only in a file named `__contract_`, after the release that stopped using the column

## Results

- Images (MEASURED on the laptop, 2026-12-21): all 8 below 100 MB compressed, 78.8 to 98.3 MB; 114 to 164 MB unpacked; ready after 5.1 to 19.8 s; 214 to 290 MiB. trivy: 0 HIGH or CRITICAL findings with a fix. Every image answers its gRPC method; [images.md](../docs/11-infrastructure/images.md)
- Before the trimming: gateway-guard 119.9 MB, anomaly-detection 101.8 MB and it did not start
- Cluster test (MEASURED, one k3s node in Docker): no payment without an answer in any step, 39,178 calls, a fifth on new connections each:
  - rolling update of feature-store: 5,882 calls, 0 failed
  - blue-green of rule-engine: the preview answered with the rule set before promotion, the Service switched; 7,825 calls, 0 failed
  - CH-01 a rule-engine pod killed: 0 failed, 139 decisions without rules (calls in flight to the killed pod)
  - CH-02 rule-engine cut off from feature-store: 0 failed, 34 without rules
  - CH-06 Redis stopped: 0 failed, every decision with some rules undecided, p99 12.5 ms
- Cost model (1x, list prices, ESTIMATE): 121,806 USD a month for three cells; 0.00167 USD a payment; 10 times the payments cost 1.62 times as much. Payback 1.5 to 2.8 months after the cut-over in the three cases (ASSUMED loss reductions)
- Smoke test: 46 of 46 checks pass (MEASURED on the laptop, 2026-12-22, kept awake): the whole decision path through ingestion p50 14.3 ms, p99 31.8 ms; 24 of 5,000 decisions degraded (limit 2%); risk-scoring p99 16.9 ms
- `gateway_test.py` (gateway-guard changed today): 37 of 37 checks pass; through the gateway p50 3.9 ms, p99 9.4 ms (Day 13: 4.1 and 7.0 ms; one run each, so the difference may be the laptop). The [test report](../docs/05-apis/gateway-test-report.md) shows the new run
- `mvn install`: 239 tests pass (230 on Day 13; new: upkeep job, Redis password, unreadable addresses)
- `check_delivery.py`: 15 services, 8 images, 8 chaos experiments, 3 cells; 29 planted mistakes found. `validate.py`: 5 overlays, strict kubeconform, Helm equal to Kustomize. `cost_model_test.py`: 827 formulas, no errors, equal to Python

## Problems

- trivy timed out after 5 minutes reading an image through the Docker socket; it now scans a saved tar
- The first images: gateway-guard 119.9 MB (32 MB of Envoy API classes, a few hundred used), anomaly-detection 101.8 MB and it failed at start: ONNX Runtime unpacks its library into `/tmp`, which is `noexec` in the pods. TrimJars now cuts the large jars and moves the library out of the jar
- rule-engine failed with `NoClassDefFoundError` after the first TrimJars: it wrote the rewritten jar with mode 600 owned by root, unreadable for user 1000. Permissions are kept now, and the image test lists unreadable files
- The scan found a HIGH finding in Guava in every image, and others in lz4-java and snappy-java; fixed versions are pinned in the parent pom
- The image test's new gRPC call found a defect in gateway-guard: a request without a source address threw an exception (UNKNOWN) instead of being refused. An unreadable address now counts in one shared counter and is refused; test added
- The cluster test found that feature-store and gateway-guard never read `REDIS_PASSWORD`, which the manifests give them from Vault. Against a Redis with a password, feature-store did not start. Both read it now; tests added. The smoke test could not find it, because its Redis has no password
- The test's own Redis was refused by the Pod Security level restricted of fraud-data (Day 10): the rule works; the test Redis now meets it
- The Argo Rollouts CRDs are too large for a client-side apply; server-side apply
- The first count of "decisions without rules" was 100%: it counted "rules:partial" (rules answered, some undecided) as missing rules. Counted apart now. In the first 30 s after a start most windows miss their 10 ms deadline; in the baseline 43% of decisions still had some rules undecided on the laptop
- LibreOffice in the container needed its own profile directory; the workbook first differed from Python by one node in India (api-gateway sized but not built): services are now built, Envoy or designed
- The smoke test needed ten runs. Two died in the warm-up with PostgreSQL statement timeouts, one of them because the Mac went to sleep for 15 minutes in the middle (the connection pool logged a clock leap of 15m30s); later runs ran under `caffeinate`. Two failed the 2% check narrowly (2.2 and 2.6%). To rule out a Day 14 regression, Day 13's commit was built in the scratchpad and run under the same conditions: 0.5% (1.2% with only the new Guava); a benchmark of rule-engine and feature-store, with and without the OpenTelemetry agent, showed no difference between the Guava versions. The first run kept awake had 0.12% and the last 0.5%: the slow runs came from the machine, not from the code
- The test itself had three weaknesses that the circuit breaker exposed: its repeat loops made up to 20 calls without a pause, all inside the 5 s a circuit stays open; its warm-up before the graph check opened the circuit to feature-store itself; and the refusal at the gateway was not repeated on 503 like the payment before it, although the guard was cold for that path too (its log shows the correct refusal). The loops now pause, the warm-up waits out the circuit, the refusal is repeated on 503 and 504. The graph check also failed with Day 13's code: the flaw predates Day 14
- A Jaeger search of up to 10,000 traces took more than 60 s once; the test waits 180 s
- The last Day 13 gateway issue (503 in the first moment after Redis freezes) was not looked at today

## Open

- Nothing of the cloud is built: regions, Aurora, ElastiCache, MSK, Route 53, Argo CD, External Secrets, Kyverno. Failover, CH-03 to CH-05, CH-07 and CH-08 are specified, not run. The 155 s of the failover are an estimate until the game day
- Pods and limits stay ASSUMED: the cluster test is one laptop node, not a load test at production scale
- Many decisions in the cluster test had some rules undecided because windows missed 10 ms on one laptop CPU per pod; whether production nodes meet it is not measured
- The signing of images and their admission (cosign, Kyverno) are designed, not built
- The Neo4j Enterprise licence is ASSUMED at 60,000 USD a year per cell, the largest uncertainty of the cost model
- The 503 after a Redis freeze at the gateway (Day 13) is still open

## Next

Day 15: master document, rubric review, consistency check, ERROR_DETECTION.md, presentation.
