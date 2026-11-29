# Day 2: Bounded Context Identification and Service Decomposition

Commit tag: Day02_Service_Decomposition
Date: [fill]
Hours worked: [fill]

## Work done

- Bounded contexts document (9 contexts)
- Service decomposition table (12 services), heuristics, boundary trade-offs, dependency check, team ownership
- C4 Level 1, DDD context map, draft C4 Level 2
- ADR-002 and ADR-003

## Decisions

- Card Management folded into case-management behind an anti-corruption layer (BD5)
- feature-store separate from customer-profile (BD3)
- Operational Analytics added as a ninth context
- Mermaid for all diagrams

## Blockers and open questions

- Critical-path orchestration owner (Day 3)
- Rule-engine counters versus feature-store velocity features (Day 7-8)

## Next

- Day 3: final C4 L2, four L3 diagrams, SLA table, persistence document
