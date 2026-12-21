# Trace path

One payment, one trace: from the edge through gRPC, the outbox and Kafka, then the choice what to keep. Design: [tracing.md](../../docs/12-observability/tracing.md), [logging.md](../../docs/12-observability/logging.md), decisions: [ADR-025](../../docs/adr/ADR-025-tail-sampling.md), [ADR-026](../../docs/adr/ADR-026-log-standard.md).

```mermaid
flowchart LR
  subgraph pods["Pods (OpenTelemetry agent, every span recorded)"]
    E["Envoy<br/>starts the trace or<br/>continues traceparent"] -->|ext_authz| G["gateway-guard"]
    E -->|"gRPC metadata"| I["transaction-ingestion"]
    I -->|"row + traceparent"| O[("outbox")]
    I --> R["risk-scoring<br/>fraud.decision.action"]
    R --> X["rule-engine, anomaly-detection,<br/>graph-analysis, feature-store"]
    O -->|"relay resumes the stored context"| K[("Kafka<br/>traceparent header,<br/>header.trace_id")]
    K --> C["graph-analysis consumer"]
  end
  pods -->|"OTLP, all spans"| A["Collector agent tier<br/>per node: allow-list,<br/>masks, route by trace id"]
  A --> S["Collector sampling tier<br/>waits 10 s for the whole trace"]
  S -->|"keep: errors, not approved, degraded,<br/>refused, slow, probe, 2% of the rest"| J[("Jaeger on Elasticsearch<br/>7 days")]
  S -->|"drop"| D["dropped"]
  pods -.->|"JSON lines with trace.id"| F["Fluent Bit<br/>masks again"] -.-> L[("Elasticsearch logs<br/>90 days online, 365 kept")]
```
