# ADR-002: Twelve-service decomposition

- Status: Accepted (Day 2). Revisited on Day 3 with the final container diagram; since Day 15 a check proves that the synchronous calls have no cycle (samples/assembly/check_consistency.py)
- Date: 2026-11-29
- Source: [PDF] 8-12 services (p.5), [ENH] boundary choices

## Context

The brief lists eight bounded contexts (pp.4-5) but its sagas, gRPC list and DR tiers name further services (Card Management, Feature Store, Analytics, Reporting, Admin tools).

## Options considered

| Option                                       | For                                                                   | Against                                                                                |
| -------------------------------------------- | --------------------------------------------------------------------- | -------------------------------------------------------------------------------------- |
| One service per brief context (8)            | Simple                                                                | Hides three engines with different scaling profiles; no home for features or analytics |
| 12 services with Card Management as a module | Every service has its own data and capability; stays within the limit | At the maximum; case-management carries orchestration and card adapter                 |
| 13+ services including Card Management       | Matches the brief's saga wording                                      | Exceeds the 8-12 range; Card Management has no logic or data of its own                |

## Decision

12 services as in docs/03-architecture/service-decomposition.md. Card Management is a module of case-management behind an anti-corruption layer.

## Consequences

- The 12 limit is reached; any new service requires merging one.
- Deviates from the brief's saga wording; rationale is BD5.
- Trade-offs per boundary are in BD1 to BD9.

## How this will be validated

- Dependency check shows no synchronous cycle (Day 3, with the final L2).
- Day 6 sagas run with the defined participants only.
