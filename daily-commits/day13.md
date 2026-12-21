# Day 13: Logging, Tracing and SLA Specification

Commit tag: Day13_Observability_Design
Date: 2026-12-21
Hours worked: [fill]

## Work done

- Three sources in `configs/observability/`: the log standard (fields, forbidden data, 8 masks with 18 test lines, levels, shipping, retention, size), tracing (propagation, sampling, span attributes, Collectors, storage, agent settings) and the SLA specification (12 objectives of the brief with SLI, place of measurement and alert, the Day 3 table, exclusions, error budget policy, promises to clients)
- A generator writes the Collector configurations (agent tier, sampling tier, laptop), the Fluent Bit configuration, the Elasticsearch mapping, templates and lifecycle policies, and the documents [logging.md](../docs/12-observability/logging.md), [tracing.md](../docs/12-observability/tracing.md) and [sla.md](../docs/12-observability/sla.md)
- A checker with 25 planted mistakes. The gate of the day: every number of the Day 3 table, the budgets and the budget steps are compared. Also: rules and alerts of Day 12 exist, retention meets Day 10, span attributes equal the Java constants and are set by the named services, sampling values exist in the contracts
- The masks three times: Java formatter, Lua script in Fluent Bit, Python reference. All pass the same 18 lines; the Lua script inside the pinned Fluent Bit image
- New Java module `observability`: JSON formatter (ECS names, unknown keys dropped, every text masked, long text cut), masks with Luhn and Verhoeff, span attributes, trace context for work outside a request, a limit for repeated log lines. Switched on for every service by the shared library
- Services: span attributes in the gRPC adapters of ingestion, risk-scoring, the three engines and the probe; one log line per decision that is not an approval; the outbox stores the trace context and the relay sends each event inside it; `header.trace_id` in the events; the relay's polling runs untraced
- Envoy starts or continues the trace and writes the trace id into its access log
- Smoke test: every service with the OpenTelemetry agent, a Collector with the generated laptop configuration and Jaeger
- New alert `GraphQuerySlow` (graph p99 above 50 ms, PDF p.15) with its runbook; the remarks left for Day 13 in the monitoring sources are closed
- ADR-025 (tail sampling in two tiers), ADR-026 (log standard, masked twice), trace path diagram

## Decisions

- Every span is recorded; the Collector keeps whole traces after 10 seconds: all errors, every decision that is not an approval, degraded, refused, slow at ingestion, probe, and 2% of the rest
- "Slow" is measured on the server span of ingestion, not on the trace: Kafka consumers continue the trace after the answer
- The formatter drops keys that the standard does not name: adding a field is a decision about data
- A card or Aadhaar number is masked only when its check digit fits, so ids and amounts stay readable
- A fallback is logged at most every 10 seconds per call and reason, with a count, not once per payment
- The SLA counts requests, not minutes; a 429 from the global limit counts against us, a client's own errors do not
- Promises to clients (99.95%, 250 ms) are looser than the internal objectives (99.99%, 200 ms) (ASSUMED)

## Results

- Smoke test with every service under the OpenTelemetry agent, all 46 checks passed (MEASURED on the laptop, 2026-12-21):
  - one trace of a payment through the gateway covers 8 services: api-gateway, gateway-guard, transaction-ingestion, risk-scoring, rule-engine, anomaly-detection, graph-analysis, feature-store, up to the Kafka consumer of graph-analysis; 38 spans
  - the event in Kafka carries the trace id in `header.trace_id`, the access log of Envoy has it, the decision line of risk-scoring has it
  - 12,233 log lines of the Java services, every one JSON with the mandatory fields; no test card number in the kept traces (1.1 MB read)
  - tail sampling: 7,647 of 7,647 step-ups and 8 of 8 declines kept; all 3,988 degraded approvals kept; 2.3% of 4,399 full approvals
  - the detection probe's payments are traced as probes (`fraud.scenario`)
- `check_observability.py`: 12 services equal to Day 3, 12 objectives with rules and alerts, 18 mask tests, 13 span attributes equal to Java, 7 sampling policies; 25 planted mistakes found
- `logging_test.py`: the 18 mask tests pass in Fluent Bit 5.2.2, at the top and nested; the configuration loads
- The three Collector configurations pass `otelcol-contrib validate` 0.167.0
- Gateway with the tracer of Envoy switched on: p50 4.1 ms, p99 7.0 ms through the gateway (Day 11: 4.1 and 6.1 ms); one run each on the laptop, so the 0.9 ms may be noise as much as the tracer. The [test report](../docs/05-apis/gateway-test-report.md) shows the new run
- `run_checks.sh`: 30 of 30 checks pass. `mvn install`: 230 tests pass. `gateway_test.py`: 37 of 37 (second run; see Problems)

## Problems

- The first collector configuration did not load: the load-balancing exporter wants its port as a string, and the components are now called `otlp_grpc` and `load_balancing`. Found by `otelcol-contrib validate`
- A latency policy on the whole trace would have kept nearly every trace, because the Kafka consumer spans come after the answer
- The relay polls every 20 ms. With the agent its database calls would have started 50 traces a second that belong to no payment
- The first smoke run stopped: six JVMs with the agent started at the same time, the load reached 42, and graph-analysis gave up on Neo4j after 2 seconds at start-up. It now waits up to 60 seconds for Neo4j before it reports ready; a request still gets no more than 2 seconds
- The second smoke run failed on the detection probe: its honest payment became a step-up. The new log line of risk-scoring showed why at once: "decided without rules, ml", degraded while the probe's JVM started with the agent. The probe counted the margin of a fallback as a detection error. It now asks again after a degraded answer, as after a lost one (ADR-024 amended, two new tests)
- At the end of that run the services reported "Failed to export spans" as ERROR: the test stopped the Collector before the services. The order is reversed
- The third run reached the trace check, and every span arrived as "missing-service-name". The redaction processor applies its allow-list to the resource as well (its README says so); `otelcol validate` cannot see that. The resource keys are now a list of their own in tracing.yaml, and the checker fails when `service.name` is not on it
- The fourth run found two plain-text lines in graph-analysis: the logger I had added for the Neo4j wait was a static field of the application class, which starts logback in its default text form before Spring Boot configures it, and the agent wrote into it. The logger is now made inside the bean method
- The trace of one payment has 38 spans, not the 24 I had estimated: feature-store answers with 12 spans (one per Redis call), ingestion 11. The storage estimate uses the measured figure; the smoke test now fails if the two drift apart by more than a quarter
- Two failures of the test itself: the decision line of a degraded payment is called `decision-degraded`, which the check did not accept (the line now also carries score and reasons); and Envoy writes its access log every 10 seconds, so the check now waits for it
- The sampling check counted 0 kept traces for every action, while the trace of the gateway payment was there. A small stack (risk-scoring, the probe, a Collector with a debug exporter) showed that the Collector kept the traces and Jaeger stored them: Jaeger 2.23 answers the search of its old API with nothing. The test now searches through API v3 (at most 10,000 traces per search) and first proves that the filter filters
- The share of approvals kept was 45%, not 2%: the policy for degraded decisions keeps every degraded approval, and in the smoke test many are degraded because customer-profile does not exist. The 2% is now measured on the full approvals (2.3% in the last run). ADR-025 names the consequence: during an outage of an engine every trace is kept
- After the trace searches, the first decision once missed rule-engine and anomaly-detection as well as the stopped graph-analysis. The graph check now warms the path first and may repeat the call
- The smoke test waited for the end of the probe's first round by looking for the text "NaN"; it read the metrics once before the last scenario had answered. It now waits until the time of the round is a number and every scenario has a value. The test from Day 12 had passed because the round used to finish before the first read
- The gateway test of Day 11 found no refusals in the security log: gateway-guard writes JSON now, and its security lines had their facts as text in the message. They are now fields of the standard (`event.action`, `event.reason`, `fraud.route`, `fraud.rate_tier`, `fraud.account`, `source.ip` masked, `http.request.id`), so the security index can be searched by them; six fields added to logging.yaml
- In one of three gateway runs, 14 of 200 requests got 503 in the first moment after Redis froze, before the guard switched to its local count. Not caused by Day 13 (the guard runs without the agent there), but the check of Day 11 allows no 503; open
- With the agent, six services starting at once take longer: feature-store missed the 60 s readiness limit of the smoke test once. The limit is 120 s with tracing
- One run failed with 28% degraded decisions while the laptop was busy with other programs (load 13 before the start); repeated with the load below 8
- The checker's first parser of the Day 3 table missed two services without a hyphen in the name; a planted mistake for the graph limit passed because "below 50 ms" also matched the p50 target. Both fixed
- The IPv4 mask also turns 127.0.0.1 into 127.0.0.0 in the logs. Intended (full addresses are personal data), but it is confusing when reading a local log

## Open

- The first requests after Redis freezes can get 503 from the gateway (once in three runs). Cause not yet found; a guess is that the guard's wait for Redis comes close to the deadline Envoy gives it
- Fluent Bit, Elasticsearch and Kibana do not run with the platform; the masks and the configuration are tested in the Fluent Bit image, the index templates only for shape
- The sampling tier runs as one Collector on the laptop, Jaeger in memory
- Exemplars from metrics to traces are not built
- The Kubernetes and Vault audit logs are specified on Day 14
- The SLA freeze gate in the pipeline is Day 14, and so is the decision about failovers and the 4.3 minutes of 99.99%

## Next

Day 14: CI/CD, multi-region topology, DR, failover runbook, Dockerfiles and manifests, chaos experiments, cost model.
