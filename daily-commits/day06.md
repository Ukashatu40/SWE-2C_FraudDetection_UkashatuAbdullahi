# Day 6: Event-Driven Architecture Specification

Commit tag: Day06_EDA_Specification
Date: 2026-12-11 to 2026-12-20 (from the commit history)
Hours worked: [fill]

## Work done

- Event model as the single source of truth: 116 events, 104 commands, 25 aggregates, 35 policies, 9 external systems (event-model.yaml)
- Event Storming diagrams and event catalogue generated from the model
- Three sagas with compensation, state machines and 11 scenarios (sagas.yaml)
- Six read models with Kafka Streams topologies, the five in the brief plus the case timeline (read-models.yaml)
- Consistency register with a maximum staleness for every asynchronous copy
- Audit and compliance service: hash chain, Merkle segments, dual authorisation, retention, pseudonymisation, with a tamper demonstration
- Contact resolution contract for notifications
- ADR-007, ADR-008, ADR-009
- Case backlog read model extended with counts per analyst and average resolution time, as p.31 asks
- Migration plan from the monolith (migration.md), missing since Day 2
- Check runner rebuilt: independent checks run together, stale generated documents and broken links now fail

## Decisions

- Orchestration for the investigation and card blocking sagas; the orchestrator lives in case-management
- The card block is the pivot: after it there is no automatic reversal
- Kafka Streams instead of ksqlDB for the read models
- Any metric that needs a fraud label is a daily batch by cohort, not a stream
- One audit chain per jurisdiction; erasure deletes the token mapping, never the entry
- During migration one system decides per card, chosen by a keyed hash

## Blockers and open questions

- India data localisation against the Singapore DR site (Days 10 and 14)
- Signing of audit events by their producers (Day 10)
- Legal reading of GDPR Article 17(3)(b)

## Next

- Day 7: rule schema, 20 rules, lifecycle, simulation, shadow mode, per-rule monitoring
