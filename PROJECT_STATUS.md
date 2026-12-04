# PROJECT_STATUS

Last updated: 2026-11-28

## Phase

| Phase | Scope | State |
|---|---|---|
| 1 | Document intelligence, requirements, checklist, inconsistency log | Drafted, awaiting owner review |
| 2 | Architecture strategy (problem analysis, AS-IS/TO-BE, decomposition, tech matrix, ADRs) | Not started |
| 3 | Engineering specifications (Days 4-14 content) | Not started |
| 4 | Reference implementation and validation | Not started |
| 5 | Final assembly, rubric review, presentation | Not started |

## Completed

- Full read of the 43-page brief (all six parts).
- Requirements traceability matrix v0.1 (unreviewed).
- 15-day checklist v0.1.
- PDF inconsistency log v0.1 (candidates only, nothing confirmed as an embedded error yet).
- ADR-001: implementation language and framework (provisional until versions are pinned).

## Pending

- Owner spot-check of the RTM against the PDF pages.
- Confirm Day 1 start date and daily hours (not yet provided).
- Create the private GitHub repo and make the first commit.
- External verification items listed in the inconsistency log (RBI 2026 directions, PCI DSS version, data localisation vs Singapore DR, Cosmos figures).

## Decisions

| ID | Decision | State |
|---|---|---|
| ADR-001 | Java + Spring Boot for the core microservices; Python for model training; ML serving path decided on Day 8 | Provisional |

## Blockers

None.

## Evidence

No implemented feature exists yet. Nothing in this repo should be read as tested until a test result is linked here.

## Next steps

1. Owner reviews Phase 1 files and corrects anything misread.
2. Create repo and commit Phase 1 pack.
3. Begin Phase 2 only after review sign-off.
