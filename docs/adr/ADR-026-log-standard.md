# ADR-026: One log format written by the service, masked twice

Status: Accepted (Day 13)
Related: ADR-009, ADR-019, ADR-025, brief pp.13-15, 36. Source: [logging.yaml](../../configs/observability/logging.yaml). Design: [logging.md](../12-observability/logging.md)

## Context

The brief wants structured JSON logs with mandatory fields, shipped by Fluent Bit to Elasticsearch (p.15), and a logging standard with PII masking and a retention policy (p.36). Card numbers must not be stored readable anywhere (PCI DSS 3.4), logs must be kept 12 months with 3 months at hand (PCI DSS 10.5.1), and CERT-In asks for 180 days in India. Twelve services written by several teams would otherwise each choose their own fields, and the first person to log a request object would write a card number into Elasticsearch.

## Decision

1. **One formatter for every Java service** ([JsonLogFormatter](../../samples/platform/observability/src/main/java/com/shieldpay/fraud/observe/JsonLogFormatter.java)), switched on by the shared library before logging starts. Field names of the Elastic Common Schema; our own under `fraud.`. Keys that are not in the standard are dropped.
2. **Trace and log are joined** by `trace.id` and `span.id`, which the OpenTelemetry agent puts into the logging context.
3. **Masking in two places.** The formatter masks every message, key-value and stack trace. Fluent Bit masks every line of the node again with a Lua script, because Envoy, Kafka, Neo4j and PostgreSQL do not use our formatter. Card and Aadhaar numbers are recognised by their check digits, so ids and amounts stay readable. Java, Lua and the Python reference pass the same 18 test lines.
4. **Few lines per payment.** One line per decision that is not an approval, per degraded decision and per refused payment. A fallback is logged at most every 10 seconds per call and reason, with a count. Approvals are counted in metrics and sampled in traces.
5. **The service writes to standard output; Fluent Bit ships.** A file on the node survives a crash of the service; a service that sends its own logs loses the last ones.
6. **Retention:** 7 days on fast nodes, 90 days online, 365 days kept, in the region of the cell. The audit trail is not a log (7 years, ADR-009).

## Alternatives considered

- **Logstash JSON encoder or Boot's ECS format.** Both write JSON, but neither drops unknown keys or masks. A custom formatter of about 150 lines is easier to review than masking added on top.
- **Masking only in Fluent Bit.** One place, but the line has already left the pod readable, and a developer running the service locally sees the card number.
- **Masking only in the service.** Misses every component we do not write.
- **A line per payment.** 2.4 million lines a day nobody reads, and each is one more place where data could leak.
- **Regular expressions without check digits.** Would mask every 16-digit id and amount, and make the logs useless for support.

## Consequences

- Three implementations of the masks have to be changed together. The shared test lines, the checker and the Fluent Bit container test make a difference visible.
- The Lua script cannot use regular expressions; it is hand-written and longer than the Java version.
- A new field needs a change of the standard, the formatter list and the Elasticsearch mapping (`dynamic: false`). That is intended: a field is a decision about data.
- Fluent Bit limits a node to 1,000 lines a second. A noisy pod can starve its neighbours on the node; the limit per call in the services is the first protection.
