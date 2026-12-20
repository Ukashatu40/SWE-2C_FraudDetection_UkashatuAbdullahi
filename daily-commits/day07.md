# Day 7: Rule Engine Configuration Framework

Commit tag: Day07_Rule_Engine_Design
Date: 2026-12-20
Hours worked: [fill]

## Work done

- Rule schema (YAML with JSON Schema), field catalogue and window registry
- 20 rules in the seven categories of the brief, each with a test that triggers it and one that just misses
- Lifecycle with three roles, versions, rollback, emergency path, atomic rule sets
- Simulation specification and a backtest on 31 days of synthetic data
- Shadow mode, per-rule monitoring with alerts
- First running services: rule-engine and feature-store (Java 25, gRPC, Redis), ports and adapters checked by ArchUnit
- Cosmos Bank case with a small demonstration
- ADR-010, ADR-011, ADR-012
- Contract changes: base amount in INR, transaction in GetFeatures, details of rule actions, degraded flag; events for a rejected review

## Decisions

- Velocity counters are recorded in feature-store during the decision, not from Kafka
- Missing values make a condition unknown; a rule triggers only when it is true
- Windows use our receive time, not the clock of the terminal
- Only two rules block on their own
- The geographic velocity topic is partitioned by card, not by country

## Results

- 75 tests and all 18 design checks pass
- Evaluate p50 1.8 to 2.0 ms, p99 4.6 to 5.1 ms over 3 runs (MEASURED, one laptop, one caller)
- Backtest (SIMULATED): detection rate 67.6%, false positive rate 2.25%. Thresholds are not tuned

## Problems

- 30 days of history are too recent for a detection rate when labels take 30 to 90 days; solved with two simulation periods
- The first shadow criterion compared the false positive rate of the whole rule set with a limit meant for one rule

## Open

- Kafka, PostgreSQL and the management API are not connected to the services
- Load with many callers is not measured
- Cosmos figures of the brief are not verified

## Next

- Day 8: ML architecture, anomaly-detection and risk-scoring
