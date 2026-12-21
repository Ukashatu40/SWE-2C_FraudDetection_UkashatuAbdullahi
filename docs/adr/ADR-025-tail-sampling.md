# ADR-025: Every span is recorded; the Collector keeps whole traces after the decision

Status: Accepted (Day 13)
Related: ADR-012, ADR-021, ADR-024, brief pp.15, 36. Source: [tracing.yaml](../../configs/observability/tracing.yaml). Design: [tracing.md](../12-observability/tracing.md)

## Context

The brief wants traces across gRPC and Kafka with one id from ingestion to decision (p.15). At the design peak of 3,000 payments a second with 38 spans each (MEASURED in the smoke test), keeping every trace would mean about 114,000 spans a second to store, mostly for approvals nobody asks about. A trace is needed for the payments that people do ask about: a declined customer, a payment sent to review, an error, a slow answer. Whether a payment is declined is known only after risk-scoring has answered. A sampler at the start of the trace (head sampling) would keep 2% of the declines as well.

## Decision

1. **The services record every span** (`parentbased_always_on`); Envoy records every request. Nothing is dropped before the end of the trace.
2. **The Collector decides when the trace is complete**, 10 seconds after its first span (`tail_sampling`). It keeps a trace that has an error; a decision that is not an approval; a degraded decision; a refused or unanswered payment; a server span of ingestion longer than 150 ms (the p95 target); a payment of the detection probe. It keeps 2% of the rest at random. Health probes and metric scrapes are dropped first.
3. **Two tiers of Collectors.** All spans of a trace must reach the same sampling Collector. An agent tier on every node therefore routes by trace id (`load_balancing` exporter) to a sampling tier of three replicas per cell (ASSUMED). The agent tier also removes every attribute that is not on an allow-list and blanks values that look like a card number, an e-mail or a token.
4. **Our own attributes** (`fraud.decision.action`, `fraud.decision.degraded`, `fraud.submission.result`, `fraud.scenario`, ...) are set in the adapters of the services through the OpenTelemetry API. The application layers do not know tracing; the architecture rules forbid it.
5. **The outbox keeps the trace context with the row.** The relay sends each event inside its payment's context, so the Kafka producer and the consumers continue the payment's trace. The relay's own polling runs untraced; otherwise it would start a trace every 20 ms.
6. **Jaeger v2 on Elasticsearch, 7 days** (ASSUMED). The audit trail keeps every decision with its explanation for 7 years; a trace adds timings, which are worth little after a week.

## Alternatives considered

- **Head sampling at 2-5% at the edge.** Simple and cheap, but loses most declines and errors, which are the traces that are read.
- **Keep everything for a short time.** About 114,000 spans a second at the design peak to index (3,000 TPS TARGET × 38 MEASURED): the largest store of the platform, mostly approvals.
- **One tier of Collectors with tail sampling.** Works only with one replica, or traces are split between replicas and decided wrongly [tail sampling README]. One replica is a single point of failure for traces.
- **Zipkin.** Also allowed by the brief. Jaeger v2 is built on the Collector, so one set of components and one configuration language.
- **Latency policy on the whole trace.** Kafka consumers continue the trace after the answer, so almost every trace would look slow. The rule looks at the server span of ingestion instead.

## Consequences

- Every span crosses the network to the agent tier, also for traces that are dropped: about 1,060 spans a second at the average of 28 TPS, 114,000 at the design peak (38 spans MEASURED per payment). The sampling tier holds about 10 seconds of traces in memory (3,000 MiB per replica).
- A spike of declines (an attack) is kept in full and fills the store faster. That is the moment the traces are wanted.
- So is an outage of an engine: every decision is then degraded and every trace is kept, about 14 times the normal volume (100% instead of 7%). Seen in the smoke test, where customer-profile does not exist and 45% of the approvals were degraded and kept. Jaeger's Elasticsearch must take such an hour; the `memory_limiter` of the Collector refuses spans before it runs out of memory, and payments are not affected.
- If a sampling replica is lost, the traces in its memory are lost: at most 10 seconds of a third of the traffic. Spans are never on the payment path, so payments are not affected.
- Approvals have only a 2% sample. A complaint about a single approved payment may have no trace; the audit trail and the logs still have the decision.
- The redaction also runs on the attributes of the resource, so the names of the service, version and environment are on the allow-list (`resource_attributes`); without them every span arrived as "missing-service-name" in the first traced smoke run.
- The redaction runs on span attributes. Messages of exceptions in span events are covered by the allow-list but not by every mask (RE2 has no look-behind): the services keep card numbers out of exceptions in the first place.
