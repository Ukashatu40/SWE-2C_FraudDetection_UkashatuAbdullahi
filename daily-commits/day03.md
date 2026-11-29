# Day 3: Container and Component Diagrams, SLAs, and Persistence

Commit tag: Day03_C4_Diagrams
Date: [fill]
Hours worked: [fill]

## Work done

- ADR-004: risk-scoring orchestrates the decision path
- Latency budget with a Monte Carlo check (samples/latency-sim)
- Service SLA specification, sizing assumptions, error budget policy
- Polyglot persistence strategy
- Final C4 Level 2 with RPC and topic labels
- C4 Level 3 for transaction-ingestion, rule-engine, anomaly-detection, risk-scoring

## Decisions

- Two latency scopes: decision path (100 ms p99) and end to end (200 ms p99)
- Graph split into bounded synchronous lookup and asynchronous deep analytics
- Persistence fails closed
- Design peak 3,000 TPS (assumed)
- Topic naming follows the p.30 convention with a fraud. prefix, provisional until Day 4
- Core banking attached to case-management (assumption)

## Blockers and open questions

- Velocity counter ownership and read-your-writes (Days 7, 8)
- Where explanations are computed (Day 8)
- Owner of the switch-vs-core-banking integrity check (Days 6, 10)
- Audit store choice (Day 6)
- Neo4j edition and replica design (Day 9)

## Next

- Day 4: Kafka topic topology, nine event schemas, Schema Registry, DLQ strategy
